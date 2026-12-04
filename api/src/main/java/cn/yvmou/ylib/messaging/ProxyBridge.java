package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.YLib;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.Messenger;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;

/**
 * Velocity / BungeeCord 代理桥接工具类。
 * <p>
 * 封装标准 {@code BungeeCord} 插件消息通道的注册、切服（{@code Connect} / {@code ConnectOther}）
 * 与跨服转发（{@code Forward}）编码逻辑；Velocity 在开启 Modern Forwarding 或 BungeeCord 兼容后原生支持该协议。
 * </p>
 */
public final class ProxyBridge {

    /** BungeeCord / Velocity 标准插件消息通道名。 */
    public static final String BUNGEECORD_CHANNEL = "BungeeCord";

    /** BungeeCord Forward 子消息最大负载长度（16 位有符号短整型上限）。 */
    public static final int MAX_FORWARD_PAYLOAD_BYTES = 32700;

    private ProxyBridge() {
    }

    /**
     * 确保指定插件已注册 {@code BungeeCord} 出站插件消息通道（幂等）。
     */
    public static void registerChannel(@NotNull Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        Messenger messenger = plugin.getServer().getMessenger();
        if (!messenger.isOutgoingChannelRegistered(plugin, BUNGEECORD_CHANNEL)) {
            messenger.registerOutgoingPluginChannel(plugin, BUNGEECORD_CHANNEL);
        }
    }

    /**
     * 注销指定插件的 {@code BungeeCord} 出站插件消息通道。
     */
    public static void unregisterChannel(@NotNull Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        Messenger messenger = plugin.getServer().getMessenger();
        if (messenger.isOutgoingChannelRegistered(plugin, BUNGEECORD_CHANNEL)) {
            messenger.unregisterOutgoingPluginChannel(plugin, BUNGEECORD_CHANNEL);
        }
    }

    /**
     * 将在线玩家切换至代理中的目标子服（使用已初始化的 {@link YLib#getYLib()} 插件实例）。
     *
     * @param player       目标在线玩家
     * @param targetServer 代理端配置的服务器名称
     * @return 是否成功发送切服指令
     */
    public static boolean connect(@NotNull Player player, @NotNull String targetServer) {
        return connect(YLib.getYLib().getPlugin(), player, targetServer);
    }

    /**
     * 将在线玩家切换至代理中的目标子服。
     *
     * @param plugin       发送消息所属插件
     * @param player       目标在线玩家
     * @param targetServer 代理端配置的服务器名称
     * @return 是否成功发送切服指令
     */
    public static boolean connect(@NotNull Plugin plugin, @NotNull Player player, @NotNull String targetServer) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(player, "player");
        if (targetServer == null || targetServer.trim().isEmpty() || !player.isOnline()) {
            return false;
        }
        registerChannel(plugin);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeUTF("Connect");
            out.writeUTF(targetServer.trim());
        } catch (IOException ex) {
            return false;
        }
        player.sendPluginMessage(plugin, BUNGEECORD_CHANNEL, baos.toByteArray());
        return true;
    }

    /**
     * 借助任意在线载体玩家将全网另一名玩家切换至目标子服（{@code ConnectOther}）。
     */
    public static boolean connectOther(
            @NotNull Plugin plugin,
            @NotNull Player carrier,
            @NotNull String targetPlayerName,
            @NotNull String targetServer
    ) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(carrier, "carrier");
        if (targetPlayerName == null || targetPlayerName.trim().isEmpty()
                || targetServer == null || targetServer.trim().isEmpty()
                || !carrier.isOnline()) {
            return false;
        }
        registerChannel(plugin);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(96);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeUTF("ConnectOther");
            out.writeUTF(targetPlayerName.trim());
            out.writeUTF(targetServer.trim());
        } catch (IOException ex) {
            return false;
        }
        carrier.sendPluginMessage(plugin, BUNGEECORD_CHANNEL, baos.toByteArray());
        return true;
    }

    /**
     * 通过 {@code BungeeCord} 的 {@code Forward} 子命令向其他子服转发自定义二进制负载。
     *
     * @param plugin            发送消息所属插件
     * @param carrier           在线载体玩家
     * @param targetServerOrAll 目标子服名称，或 {@code "ALL"} / {@code "ONLINE"}
     * @param subChannel        自定义子频道名
     * @param payload           待转发的二进制数据（不得超过 {@link #MAX_FORWARD_PAYLOAD_BYTES} 字节）
     * @return 是否成功发送
     */
    public static boolean sendForward(
            @NotNull Plugin plugin,
            @NotNull Player carrier,
            @NotNull String targetServerOrAll,
            @NotNull String subChannel,
            @NotNull byte[] payload
    ) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(carrier, "carrier");
        Objects.requireNonNull(payload, "payload");
        if (!carrier.isOnline()
                || targetServerOrAll == null || targetServerOrAll.trim().isEmpty()
                || subChannel == null || subChannel.trim().isEmpty()
                || payload.length > MAX_FORWARD_PAYLOAD_BYTES) {
            return false;
        }
        registerChannel(plugin);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64 + payload.length);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeUTF("Forward");
            out.writeUTF(targetServerOrAll.trim());
            out.writeUTF(subChannel.trim());
            out.writeShort(payload.length);
            out.write(payload);
        } catch (IOException ex) {
            return false;
        }
        carrier.sendPluginMessage(plugin, BUNGEECORD_CHANNEL, baos.toByteArray());
        return true;
    }
}
