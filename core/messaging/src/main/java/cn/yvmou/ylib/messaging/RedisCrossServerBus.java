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
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 零外部重型依赖的纯 Java Socket RESP2 Redis Pub/Sub 跨服总线。
 * <ul>
 *   <li>独立守护线程长连接 {@code PSUBSCRIBE <channelPrefix>*}，支持模块运行期动态订阅/退订且无需重连；</li>
 *   <li>断线指数退避自动重连 + {@code PING} 心跳保活；</li>
 *   <li>发布通道复用独立连接（遇断线自动重建重试一次），并自动过滤本服 {@code serverId} 回环。</li>
 * </ul>
 */
final class RedisCrossServerBus extends AbstractCrossServerBus {

    private static final int MAX_RESP_BYTES = 4 * 1024 * 1024;
    private static final int MAX_RESP_ARRAY_COUNT = 1024;
    private static final long INITIAL_BACKOFF_MS = 1000L;
    private static final long MAX_BACKOFF_MS = 30000L;

    private final UniversalScheduler scheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object publishLock = new Object();

    private volatile Thread subThread;
    private volatile Socket subSocket;
    private Socket pubSocket;
    private InputStream pubIn;
    private OutputStream pubOut;

    RedisCrossServerBus(
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Logger logger
    ) {
        super(config, logger);
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @Override
    @NotNull
    public String describe() {
        return "Redis-PubSub(" + config.getRedisHost() + ":" + config.getRedisPort()
                + "/db" + config.getRedisDatabase() + ", prefix=" + config.getChannelPrefix() + ")";
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                runSubscribeLoop();
            }
        }, "YLib-RedisSub-" + getServerId());
        thread.setDaemon(true);
        this.subThread = thread;
        thread.start();
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void publish(@NotNull final String channel, @NotNull final String payload) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(payload, "payload");
        if (!running.get()) {
            return;
        }
        final String full = fullChannel(channel);
        final String wire = WireCodec.encode(getServerId(), System.currentTimeMillis(), payload);
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                publishSync(full, wire);
            }
        });
    }

    @Override
    public void close() {
        running.set(false);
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
    }

    private void runSubscribeLoop() {
        long backoffMs = INITIAL_BACKOFF_MS;
        String pattern = config.getChannelPrefix() + "*";

        while (running.get()) {
            Socket socket = null;
            try {
                socket = openSocket(config.getRedisReadTimeoutMs());
                subSocket = socket;
                OutputStream out = new BufferedOutputStream(socket.getOutputStream());
                InputStream in = new BufferedInputStream(socket.getInputStream());

                authAndSelect(in, out);
                writeCommand(out, "PSUBSCRIBE", pattern);
                out.flush();
                backoffMs = INITIAL_BACKOFF_MS;

                boolean awaitingPong = false;
                while (running.get()) {
                    Object resp;
                    try {
                        resp = readResp(in, true);
                    } catch (SocketTimeoutException timeout) {
                        if (awaitingPong) {
                            throw new IOException("Redis PING timed out", timeout);
                        }
                        awaitingPong = true;
                        writeCommand(out, "PING");
                        out.flush();
                        continue;
                    }
                    if (resp == null) {
                        break;
                    }
                    awaitingPong = false;
                    handleSubscribeFrame(resp);
                }
            } catch (Exception ex) {
                if (running.get()) {
                    logWarn("Redis cross-server subscriber disconnected (" + ex.getMessage()
                            + "), retrying in " + (backoffMs / 1000L) + "s");
                    try {
                        Thread.sleep(backoffMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    backoffMs = Math.min(MAX_BACKOFF_MS, backoffMs * 2L);
                }
            } finally {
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
        String fullChannel = null;
        String rawBody = null;

        if ("pmessage".equalsIgnoreCase(kind) && arr.size() >= 4) {
            fullChannel = arr.get(2) == null ? null : String.valueOf(arr.get(2));
            rawBody = arr.get(3) == null ? null : String.valueOf(arr.get(3));
        } else if ("message".equalsIgnoreCase(kind) && arr.size() >= 3) {
            fullChannel = arr.get(1) == null ? null : String.valueOf(arr.get(1));
            rawBody = arr.get(2) == null ? null : String.valueOf(arr.get(2));
        }
        if (fullChannel == null || rawBody == null) {
            return;
        }

        final String logicalChannel = stripPrefix(fullChannel);
        if (logicalChannel == null || logicalChannel.isEmpty()) {
            return;
        }
        final WireCodec.Decoded decoded = WireCodec.decode(rawBody);
        if (decoded == null || getServerId().equals(decoded.sourceServer)) {
            return;
        }
        final BusMessage message = new BusMessage(
                logicalChannel, decoded.sourceServer, decoded.payload, decoded.timestamp);
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                dispatch(message);
            }
        });
    }

    private void publishSync(@NotNull String fullChannel, @NotNull String wireBody) {
        synchronized (publishLock) {
            if (!running.get()) {
                return;
            }
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    ensurePublishSocket();
                    writeCommand(pubOut, "PUBLISH", fullChannel, wireBody);
                    pubOut.flush();
                    readResp(pubIn, false);
                    return;
                } catch (IOException ex) {
                    closePublishSocket();
                    if (attempt == 1) {
                        logWarn("Redis cross-server publish failed on '" + fullChannel + "': " + ex.getMessage());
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
        Socket socket = openSocket(config.getRedisConnectTimeoutMs());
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
    }

    private void closePublishSocket() {
        closeQuietly(pubSocket);
        pubSocket = null;
        pubIn = null;
        pubOut = null;
    }

    private Socket openSocket(int readTimeoutMs) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(config.getRedisHost(), config.getRedisPort()), config.getRedisConnectTimeoutMs());
        socket.setTcpNoDelay(true);
        socket.setKeepAlive(true);
        if (readTimeoutMs > 0) {
            socket.setSoTimeout(readTimeoutMs);
        }
        return socket;
    }

    private void authAndSelect(@NotNull InputStream in, @NotNull OutputStream out) throws IOException {
        String password = config.getRedisPassword();
        if (!password.isEmpty()) {
            writeCommand(out, "AUTH", password);
            out.flush();
            readResp(in, false);
        }
        int db = config.getRedisDatabase();
        if (db > 0) {
            writeCommand(out, "SELECT", String.valueOf(db));
            out.flush();
            readResp(in, false);
        }
    }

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
