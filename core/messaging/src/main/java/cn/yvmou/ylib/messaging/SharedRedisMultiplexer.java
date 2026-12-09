package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 全服共享 Redis 底层连接与 Pub/Sub 订阅多路复用器（纯 Java Socket RESP2，零重型依赖）。
 * <ul>
 *   <li>按 {@code (host, port, database, password)} 端点指纹复用底层连接：同一 Redis 端点在全服仅维持
 *       <b>1 条共享订阅长连接（单守护线程） + 1 条按需惰性建立的共享发布连接</b>；</li>
 *   <li>各插件注册不同 {@code channelPrefix} 时动态发送 {@code PSUBSCRIBE}，卸载时按引用计数仅摘除自身路由，
 *       仅在该模式最后一个监听者离开时发送 {@code PUNSUBSCRIBE}，仅在该端点无任何挂接总线时才释放物理连接；</li>
 *   <li>入站 {@code pmessage} 精确按匹配模式路由至对应插件，零重复投递、零跨插件串话，并保持按总线 {@code serverId} 回环过滤。</li>
 * </ul>
 */
public final class SharedRedisMultiplexer {

    private static final int MAX_RESP_BYTES = 4 * 1024 * 1024;
    private static final int MAX_RESP_ARRAY_COUNT = 1024;
    private static final long INITIAL_BACKOFF_MS = 1000L;
    private static final long MAX_BACKOFF_MS = 30000L;

    private static final SharedRedisMultiplexer GLOBAL = new SharedRedisMultiplexer();

    @NotNull
    public static SharedRedisMultiplexer global() {
        return GLOBAL;
    }

    private final Object managerLock = new Object();
    private final Map<EndpointKey, SharedRedisEndpoint> endpoints =
            new LinkedHashMap<EndpointKey, SharedRedisEndpoint>();

    public SharedRedisMultiplexer() {
    }

    @NotNull
    BusRegistration attach(
            @NotNull String ownerPluginName,
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Logger logger,
            @NotNull Consumer<BusMessage> dispatcher
    ) {
        EndpointKey key = EndpointKey.from(config);
        SharedRedisEndpoint endpoint;
        BusRegistration reg;
        synchronized (managerLock) {
            endpoint = endpoints.get(key);
            if (endpoint == null || endpoint.isClosed()) {
                endpoint = new SharedRedisEndpoint(key, config, logger);
                endpoints.put(key, endpoint);
            }
            reg = new BusRegistration(endpoint, ownerPluginName, config, scheduler, logger, dispatcher);
            endpoint.addRegistration(reg);
        }
        return reg;
    }

    void detach(@NotNull BusRegistration reg) {
        SharedRedisEndpoint toClose = null;
        synchronized (managerLock) {
            SharedRedisEndpoint endpoint = reg.endpoint;
            boolean empty = endpoint.removeRegistration(reg);
            if (empty) {
                if (endpoints.get(endpoint.key) == endpoint) {
                    endpoints.remove(endpoint.key);
                }
                toClose = endpoint;
            }
        }
        if (toClose != null) {
            toClose.closeEndpoint();
        }
    }

    @NotNull
    public RedisBusSnapshot snapshot() {
        List<SharedRedisEndpoint> snapshot;
        synchronized (managerLock) {
            snapshot = new ArrayList<SharedRedisEndpoint>(endpoints.values());
        }
        List<RedisBusSnapshot.EndpointStats> list =
                new ArrayList<RedisBusSnapshot.EndpointStats>(snapshot.size());
        for (SharedRedisEndpoint ep : snapshot) {
            list.add(ep.stats());
        }
        return new RedisBusSnapshot(list);
    }

    public void shutdownAll() {
        List<SharedRedisEndpoint> toClose;
        synchronized (managerLock) {
            toClose = new ArrayList<SharedRedisEndpoint>(endpoints.values());
            endpoints.clear();
        }
        for (SharedRedisEndpoint ep : toClose) {
            ep.closeEndpoint();
        }
    }

    // ==================== 端点指纹与租约句柄 ====================

    static final class EndpointKey {
        final String host;
        final int port;
        final int database;
        final String password;

        EndpointKey(String host, int port, int database, String password) {
            this.host = host.trim().toLowerCase(Locale.ROOT);
            this.port = port;
            this.database = database;
            this.password = password;
        }

        static EndpointKey from(@NotNull CrossServerConfig config) {
            return new EndpointKey(
                    config.getRedisHost(),
                    config.getRedisPort(),
                    config.getRedisDatabase(),
                    config.getRedisPassword()
            );
        }

        @NotNull
        String displayLabel() {
            return host + ":" + port + "/db" + database;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof EndpointKey)) return false;
            EndpointKey that = (EndpointKey) o;
            return port == that.port
                    && database == that.database
                    && host.equals(that.host)
                    && password.equals(that.password);
        }

        @Override
        public int hashCode() {
            return Objects.hash(host, port, database, password);
        }
    }

    static final class BusRegistration {
        final SharedRedisEndpoint endpoint;
        final String ownerPluginName;
        final String serverId;
        final String channelPrefix;
        final String pattern;
        final UniversalScheduler scheduler;
        @Nullable
        final Logger logger;
        final Consumer<BusMessage> dispatcher;
        final AtomicBoolean active = new AtomicBoolean(true);

        BusRegistration(
                SharedRedisEndpoint endpoint,
                String ownerPluginName,
                CrossServerConfig config,
                UniversalScheduler scheduler,
                @Nullable Logger logger,
                Consumer<BusMessage> dispatcher
        ) {
            this.endpoint = endpoint;
            this.ownerPluginName = ownerPluginName;
            this.serverId = config.getServerId();
            this.channelPrefix = config.getChannelPrefix();
            this.pattern = this.channelPrefix + "*";
            this.scheduler = scheduler;
            this.logger = logger;
            this.dispatcher = dispatcher;
        }

        @Nullable
        String stripPrefix(@Nullable String fullChannel) {
            if (fullChannel == null) {
                return null;
            }
            if (channelPrefix.isEmpty()) {
                return fullChannel;
            }
            if (!fullChannel.startsWith(channelPrefix)) {
                return null;
            }
            return fullChannel.substring(channelPrefix.length());
        }

        void publishSync(@NotNull String fullChannel, @NotNull String wireBody) {
            if (!active.get()) {
                return;
            }
            endpoint.publishSync(fullChannel, wireBody, logger);
        }
    }

    // ==================== 共享端点连接实现 ====================

    private static final class SharedRedisEndpoint {
        final EndpointKey key;
        private final int connectTimeoutMs;
        private final int readTimeoutMs;
        @Nullable
        private final Logger defaultLogger;

        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Object subWriteLock = new Object();
        private final Object publishLock = new Object();

        private final ConcurrentHashMap<String, CopyOnWriteArrayList<BusRegistration>> patternMap =
                new ConcurrentHashMap<String, CopyOnWriteArrayList<BusRegistration>>();
        private final CopyOnWriteArrayList<BusRegistration> allRegistrations =
                new CopyOnWriteArrayList<BusRegistration>();

        private final AtomicLong publishedCount = new AtomicLong(0L);
        private final AtomicLong receivedCount = new AtomicLong(0L);

        private volatile Thread subThread;
        private volatile Socket subSocket;
        private volatile OutputStream subOut;
        private volatile boolean subConnected;

        private Socket pubSocket;
        private InputStream pubIn;
        private OutputStream pubOut;
        private volatile boolean pubConnected;

        SharedRedisEndpoint(@NotNull EndpointKey key, @NotNull CrossServerConfig config, @Nullable Logger logger) {
            this.key = key;
            this.connectTimeoutMs = config.getRedisConnectTimeoutMs();
            this.readTimeoutMs = config.getRedisReadTimeoutMs();
            this.defaultLogger = logger;
        }

        boolean isClosed() {
            return closed.get();
        }

        void addRegistration(@NotNull BusRegistration reg) {
            boolean newPattern = false;
            CopyOnWriteArrayList<BusRegistration> list = patternMap.get(reg.pattern);
            if (list == null) {
                CopyOnWriteArrayList<BusRegistration> created = new CopyOnWriteArrayList<BusRegistration>();
                CopyOnWriteArrayList<BusRegistration> existing = patternMap.putIfAbsent(reg.pattern, created);
                if (existing == null) {
                    list = created;
                    newPattern = true;
                } else {
                    list = existing;
                }
            }
            list.add(reg);
            allRegistrations.add(reg);

            ensureSubscriberThreadStarted();

            if (newPattern) {
                synchronized (subWriteLock) {
                    if (subConnected && subOut != null && !closed.get()) {
                        try {
                            writeCommand(subOut, "PSUBSCRIBE", reg.pattern);
                            subOut.flush();
                        } catch (IOException ignored) {
                            // 读循环会感知断线并重连，重连后自动全量重订 patternMap
                        }
                    }
                }
            }
        }

        boolean removeRegistration(@NotNull BusRegistration reg) {
            reg.active.set(false);
            allRegistrations.remove(reg);
            boolean removedPattern = false;
            CopyOnWriteArrayList<BusRegistration> list = patternMap.get(reg.pattern);
            if (list != null) {
                list.remove(reg);
                if (list.isEmpty()) {
                    if (patternMap.remove(reg.pattern, list)) {
                        removedPattern = true;
                    }
                }
            }
            boolean empty = allRegistrations.isEmpty();
            if (removedPattern && !empty) {
                synchronized (subWriteLock) {
                    if (subConnected && subOut != null && !closed.get()) {
                        try {
                            writeCommand(subOut, "PUNSUBSCRIBE", reg.pattern);
                            subOut.flush();
                        } catch (IOException ignored) {
                        }
                    }
                }
            }
            return empty;
        }

        private void ensureSubscriberThreadStarted() {
            if (subThread != null || closed.get()) {
                return;
            }
            synchronized (this) {
                if (subThread != null || closed.get()) {
                    return;
                }
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        runSubscribeLoop();
                    }
                }, "YLib-RedisMux-" + key.displayLabel());
                thread.setDaemon(true);
                this.subThread = thread;
                thread.start();
            }
        }

        void closeEndpoint() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            synchronized (subWriteLock) {
                subConnected = false;
                subOut = null;
            }
            closeQuietly(subSocket);
            subSocket = null;
            Thread thread = subThread;
            subThread = null;
            if (thread != null) {
                thread.interrupt();
            }
            synchronized (publishLock) {
                closePublishSocket();
            }
            allRegistrations.clear();
            patternMap.clear();
        }

        private void runSubscribeLoop() {
            long backoffMs = INITIAL_BACKOFF_MS;

            while (!closed.get()) {
                Socket socket = null;
                try {
                    socket = openSocket(readTimeoutMs);
                    subSocket = socket;
                    OutputStream out = new BufferedOutputStream(socket.getOutputStream());
                    InputStream in = new BufferedInputStream(socket.getInputStream());

                    authAndSelect(in, out);

                    synchronized (subWriteLock) {
                        if (closed.get()) {
                            break;
                        }
                        this.subOut = out;
                        this.subConnected = true;
                        List<String> patterns = new ArrayList<String>(patternMap.keySet());
                        if (!patterns.isEmpty()) {
                            String[] cmd = new String[patterns.size() + 1];
                            cmd[0] = "PSUBSCRIBE";
                            for (int i = 0; i < patterns.size(); i++) {
                                cmd[i + 1] = patterns.get(i);
                            }
                            writeCommand(out, cmd);
                            out.flush();
                        }
                    }
                    backoffMs = INITIAL_BACKOFF_MS;

                    boolean awaitingPong = false;
                    while (!closed.get()) {
                        Object resp;
                        try {
                            resp = readResp(in, true);
                        } catch (SocketTimeoutException timeout) {
                            if (awaitingPong) {
                                throw new IOException("Redis PING timed out", timeout);
                            }
                            awaitingPong = true;
                            synchronized (subWriteLock) {
                                writeCommand(out, "PING");
                                out.flush();
                            }
                            continue;
                        }
                        if (resp == null) {
                            break;
                        }
                        awaitingPong = false;
                        handleSubscribeFrame(resp);
                    }
                } catch (Exception ex) {
                    if (!closed.get()) {
                        logWarn("Shared Redis subscriber [" + key.displayLabel() + "] disconnected ("
                                + ex.getMessage() + "), retrying in " + (backoffMs / 1000L) + "s");
                        try {
                            Thread.sleep(backoffMs);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                        backoffMs = Math.min(MAX_BACKOFF_MS, backoffMs * 2L);
                    }
                } finally {
                    synchronized (subWriteLock) {
                        if (subSocket == socket) {
                            subConnected = false;
                            subOut = null;
                        }
                    }
                    closeQuietly(socket);
                    if (subSocket == socket) {
                        subSocket = null;
                    }
                }
            }
        }

        private void handleSubscribeFrame(@NotNull Object resp) {
            if (!(resp instanceof List<?>)) {
                return;
            }
            List<?> arr = (List<?>) resp;
            if (arr.isEmpty()) {
                return;
            }
            String kind = String.valueOf(arr.get(0));
            String matchedPattern = null;
            String fullChannel = null;
            String rawBody = null;

            if ("pmessage".equalsIgnoreCase(kind) && arr.size() >= 4) {
                matchedPattern = arr.get(1) == null ? null : String.valueOf(arr.get(1));
                fullChannel = arr.get(2) == null ? null : String.valueOf(arr.get(2));
                rawBody = arr.get(3) == null ? null : String.valueOf(arr.get(3));
            } else if ("message".equalsIgnoreCase(kind) && arr.size() >= 3) {
                fullChannel = arr.get(1) == null ? null : String.valueOf(arr.get(1));
                rawBody = arr.get(2) == null ? null : String.valueOf(arr.get(2));
            }
            if (fullChannel == null || rawBody == null) {
                return;
            }

            final WireCodec.Decoded decoded = WireCodec.decode(rawBody);
            if (decoded == null) {
                return;
            }

            List<BusRegistration> targets;
            if (matchedPattern != null) {
                targets = patternMap.get(matchedPattern);
                if (targets == null || targets.isEmpty()) {
                    return;
                }
            } else {
                targets = allRegistrations;
            }

            boolean anyDelivered = false;
            for (final BusRegistration reg : targets) {
                if (!reg.active.get()) {
                    continue;
                }
                String logicalChannel = reg.stripPrefix(fullChannel);
                if (logicalChannel == null || logicalChannel.isEmpty()) {
                    continue;
                }
                if (reg.serverId.equals(decoded.sourceServer)) {
                    continue;
                }
                anyDelivered = true;
                final BusMessage msg = new BusMessage(
                        logicalChannel, decoded.sourceServer, decoded.payload, decoded.timestamp);
                try {
                    reg.scheduler.runAsync(new Runnable() {
                        @Override
                        public void run() {
                            if (reg.active.get()) {
                                reg.dispatcher.accept(msg);
                            }
                        }
                    });
                } catch (Throwable ex) {
                    if (reg.logger != null) {
                        reg.logger.warn("[YLib-RedisMux] Failed to dispatch message to plugin "
                                + reg.ownerPluginName + " on channel " + logicalChannel + ": " + ex.getMessage());
                    }
                }
            }
            if (anyDelivered) {
                receivedCount.incrementAndGet();
            }
        }

        void publishSync(@NotNull String fullChannel, @NotNull String wireBody, @Nullable Logger callerLogger) {
            synchronized (publishLock) {
                if (closed.get()) {
                    return;
                }
                for (int attempt = 0; attempt < 2; attempt++) {
                    try {
                        ensurePublishSocket();
                        writeCommand(pubOut, "PUBLISH", fullChannel, wireBody);
                        pubOut.flush();
                        readResp(pubIn, false);
                        publishedCount.incrementAndGet();
                        return;
                    } catch (IOException ex) {
                        closePublishSocket();
                        if (attempt == 1) {
                            Logger log = callerLogger != null ? callerLogger : defaultLogger;
                            if (log != null) {
                                log.warn("Shared Redis publish failed on '{}' [{}]: {}",
                                        fullChannel, key.displayLabel(), ex.getMessage());
                            }
                        }
                    }
                }
            }
        }

        private void ensurePublishSocket() throws IOException {
            if (pubSocket != null && !pubSocket.isClosed() && pubSocket.isConnected()) {
                return;
            }
            closePublishSocket();
            Socket socket = openSocket(connectTimeoutMs);
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            InputStream in = new BufferedInputStream(socket.getInputStream());
            try {
                authAndSelect(in, out);
            } catch (IOException ex) {
                closeQuietly(socket);
                throw ex;
            }
            this.pubSocket = socket;
            this.pubIn = in;
            this.pubOut = out;
            this.pubConnected = true;
        }

        private void closePublishSocket() {
            pubConnected = false;
            closeQuietly(pubSocket);
            pubSocket = null;
            pubIn = null;
            pubOut = null;
        }

        private Socket openSocket(int soTimeoutMs) throws IOException {
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress(key.host, key.port), connectTimeoutMs);
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            if (soTimeoutMs > 0) {
                socket.setSoTimeout(soTimeoutMs);
            }
            return socket;
        }

        private void authAndSelect(@NotNull InputStream in, @NotNull OutputStream out) throws IOException {
            if (!key.password.isEmpty()) {
                writeCommand(out, "AUTH", key.password);
                out.flush();
                readResp(in, false);
            }
            if (key.database > 0) {
                writeCommand(out, "SELECT", String.valueOf(key.database));
                out.flush();
                readResp(in, false);
            }
        }

        private void logWarn(@NotNull String message) {
            if (defaultLogger != null) {
                defaultLogger.warn(message);
            }
        }

        @NotNull
        RedisBusSnapshot.EndpointStats stats() {
            List<String> patterns = new ArrayList<String>(patternMap.keySet());
            Collections.sort(patterns);
            Set<String> plugins = new LinkedHashSet<String>();
            int busCount = 0;
            for (BusRegistration reg : allRegistrations) {
                if (reg.active.get()) {
                    busCount++;
                    plugins.add(reg.ownerPluginName);
                }
            }
            return new RedisBusSnapshot.EndpointStats(
                    key.displayLabel(),
                    subConnected,
                    pubConnected,
                    patterns,
                    new ArrayList<String>(plugins),
                    busCount,
                    publishedCount.get(),
                    receivedCount.get()
            );
        }
    }

    // ==================== RESP2 编解码公共工具 ====================

    static void writeCommand(@NotNull OutputStream out, @NotNull String... args) throws IOException {
        out.write(('*' + String.valueOf(args.length) + "\r\n").getBytes(StandardCharsets.UTF_8));
        for (String arg : args) {
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            out.write(('$' + String.valueOf(bytes.length) + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    @Nullable
    static Object readResp(@NotNull InputStream in, boolean allowEof) throws IOException {
        int prefix = in.read();
        if (prefix < 0) {
            if (allowEof) {
                return null;
            }
            throw new IOException("EOF while reading RESP frame");
        }
        switch (prefix) {
            case '+':
                return readLine(in);
            case '-':
                throw new IOException("Redis error: " + readLine(in));
            case ':':
                return Long.parseLong(readLine(in));
            case '$': {
                int len = Integer.parseInt(readLine(in));
                if (len < 0) {
                    return null;
                }
                if (len > MAX_RESP_BYTES) {
                    throw new IOException("RESP bulk string exceeds limit: " + len);
                }
                byte[] buf = readFully(in, len);
                int cr = in.read();
                int lf = in.read();
                if (cr != '\r' || lf != '\n') {
                    throw new IOException("Malformed RESP bulk string terminator");
                }
                return new String(buf, StandardCharsets.UTF_8);
            }
            case '*': {
                int count = Integer.parseInt(readLine(in));
                if (count < 0) {
                    return null;
                }
                if (count > MAX_RESP_ARRAY_COUNT) {
                    throw new IOException("RESP array count exceeds limit: " + count);
                }
                List<Object> list = new ArrayList<Object>(count);
                for (int i = 0; i < count; i++) {
                    list.add(readResp(in, false));
                }
                return list;
            }
            default:
                throw new IOException("Unexpected RESP prefix: " + (char) prefix);
        }
    }

    private static byte[] readFully(@NotNull InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(buf, offset, length - offset);
            if (read < 0) {
                throw new IOException("EOF while reading RESP bulk string: expected " + length + ", got " + offset);
            }
            offset += read;
        }
        return buf;
    }

    private static String readLine(@NotNull InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        int prev = -1;
        int cur;
        while ((cur = in.read()) >= 0) {
            if (prev == '\r' && cur == '\n') {
                byte[] raw = baos.toByteArray();
                return new String(raw, 0, Math.max(0, raw.length - 1), StandardCharsets.UTF_8);
            }
            if (baos.size() >= MAX_RESP_BYTES) {
                throw new IOException("RESP line exceeds limit: " + MAX_RESP_BYTES);
            }
            baos.write(cur);
            prev = cur;
        }
        throw new IOException("EOF while reading RESP line");
    }

    private static void closeQuietly(@Nullable Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
