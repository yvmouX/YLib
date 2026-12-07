package cn.yvmou.ylib.permission;

import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 配置驱动的动态权限注册器（Canvas / Folia / Paper / Spigot 通用）。
 * <p>
 * 用于插件把配置文件中动态声明的权限节点（如套装特效、商店分组、自定义称号等）在运行期注册到 Bukkit
 * {@link PluginManager}，并自动挂载到通配父权限（如 {@code myplugin.vfx.*}）下；热重载时自动增删差异并
 * 线程安全地为在线玩家刷新权限树，避免每新增一条配置就修改 {@code plugin.yml} 并重编 jar。
 * </p>
 * <ul>
 *     <li>绝不覆盖已在 {@code plugin.yml} 或由其他插件声明的已有权限；</li>
 *     <li>卸载或重载移除条目时，仅注销由本注册器创建的动态节点，不误伤外部权限；</li>
 *     <li>Folia / Canvas 上通过 {@link UniversalScheduler} 切到玩家实体线程调用 {@code recalculatePermissions()}。</li>
 * </ul>
 */
public final class PermissionRegistry {

    private final Plugin plugin;
    @Nullable
    private final Supplier<UniversalScheduler> schedulerSupplier;
    @Nullable
    private final Server serverOverride;

    /** 由本注册器创建的权限名（小写规范化键 -> 原始权限名） */
    private final Map<String, String> ownedPermissions = new HashMap<String, String>();
    /** 由本注册器挂到各父权限上的动态子权限（父权限小写键 -> 子权限原始名集合） */
    private final Map<String, Set<String>> managedChildrenByParent = new HashMap<String, Set<String>>();

    public PermissionRegistry(@NotNull Plugin plugin, @Nullable Supplier<UniversalScheduler> schedulerSupplier) {
        this(plugin, schedulerSupplier, null);
    }

    /** 仅供单元测试注入 mock {@link Server} 使用。 */
    PermissionRegistry(
            @NotNull Plugin plugin,
            @Nullable Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Server serverOverride
    ) {
        if (plugin == null) {
            throw new IllegalArgumentException("plugin must not be null");
        }
        this.plugin = plugin;
        this.schedulerSupplier = schedulerSupplier;
        this.serverOverride = serverOverride;
    }

    /**
     * 若权限尚未在 {@link PluginManager} 中注册，则按指定默认值注册它。
     * 已存在的权限保持原样返回 {@code false}。
     */
    public synchronized boolean register(@NotNull String name, @NotNull PermissionDefault defaultValue) {
        return register(name, null, defaultValue);
    }

    /**
     * 若权限尚未在 {@link PluginManager} 中注册，则按指定描述与默认值注册它。
     */
    public synchronized boolean register(
            @NotNull String name,
            @Nullable String description,
            @NotNull PermissionDefault defaultValue
    ) {
        String normalized = normalizeName(name);
        if (normalized == null) {
            return false;
        }
        if (defaultValue == null) {
            throw new IllegalArgumentException("defaultValue must not be null");
        }
        PluginManager pm = resolvePluginManager();
        if (pm == null) {
            return false;
        }
        if (pm.getPermission(normalized) != null) {
            return false;
        }
        Permission perm = description == null
                ? new Permission(normalized, defaultValue)
                : new Permission(normalized, description, defaultValue);
        pm.addPermission(perm);
        ownedPermissions.put(keyOf(normalized), normalized);
        recalculateOnlinePlayers();
        return true;
    }

    /**
     * 将一组配置驱动的子权限同步挂载到通配父权限（如 {@code yarmorvfx.vfx.*}）下。
     * <p>
     * 适合在 {@code onEnable} 与热重载时反复调用：新增的节点会被注册并挂入父权限，
     * 配置中删掉的旧动态节点会从父权限解绑（若无其他父权限引用且由本注册器创建，则同时注销）。
     * </p>
     *
     * @param parentPermission 父/通配权限名（如 {@code yarmorvfx.vfx.*}）
     * @param parentDefault    父权限尚未声明时的默认授权策略（如 {@link PermissionDefault#OP}）
     * @param childPermissions 本次生效的全部子权限名集合（空串与重复项自动忽略）
     * @param childDefault     子权限尚未声明时的默认授权策略（如 {@link PermissionDefault#FALSE}）
     * @return 本次挂载到父权限的有效子权限数量
     */
    public synchronized int syncWildcard(
            @NotNull String parentPermission,
            @NotNull PermissionDefault parentDefault,
            @NotNull Collection<String> childPermissions,
            @NotNull PermissionDefault childDefault
    ) {
        String parentName = normalizeName(parentPermission);
        if (parentName == null) {
            throw new IllegalArgumentException("parentPermission must not be blank");
        }
        if (parentDefault == null || childDefault == null) {
            throw new IllegalArgumentException("PermissionDefault must not be null");
        }
        PluginManager pm = resolvePluginManager();
        if (pm == null) {
            return 0;
        }

        String parentKey = keyOf(parentName);
        boolean changed = false;

        Permission parent = pm.getPermission(parentName);
        if (parent == null) {
            parent = new Permission(parentName, parentDefault);
            pm.addPermission(parent);
            ownedPermissions.put(parentKey, parentName);
            changed = true;
        }

        // 1. 清洗目标子权限列表（去空、去重、排除自引用）
        Set<String> desired = new LinkedHashSet<String>();
        Map<String, String> desiredByKey = new HashMap<String, String>();
        if (childPermissions != null) {
            for (String raw : childPermissions) {
                String childName = normalizeName(raw);
                if (childName == null) {
                    continue;
                }
                String childKey = keyOf(childName);
                if (childKey.equals(parentKey) || desiredByKey.containsKey(childKey)) {
                    continue;
                }
                desired.add(childName);
                desiredByKey.put(childKey, childName);
            }
        }

        // 2. 移除本次不再存在的旧动态子权限
        Set<String> previous = managedChildrenByParent.get(parentKey);
        if (previous != null) {
            for (String oldChild : previous) {
                String oldKey = keyOf(oldChild);
                if (!desiredByKey.containsKey(oldKey)) {
                    if (parent.getChildren().remove(oldChild) != null) {
                        changed = true;
                    }
                    if (!isReferencedByOtherParent(parentKey, oldKey) && ownedPermissions.remove(oldKey) != null) {
                        Permission existing = pm.getPermission(oldChild);
                        if (existing != null) {
                            pm.removePermission(existing);
                            changed = true;
                        }
                    }
                }
            }
        }

        // 3. 注册并挂载本次生效的子权限
        for (String childName : desired) {
            String childKey = keyOf(childName);
            if (pm.getPermission(childName) == null) {
                pm.addPermission(new Permission(childName, childDefault));
                ownedPermissions.put(childKey, childName);
                changed = true;
            }
            Boolean prevFlag = parent.getChildren().put(childName, Boolean.TRUE);
            if (!Boolean.TRUE.equals(prevFlag)) {
                changed = true;
            }
        }

        if (desired.isEmpty()) {
            managedChildrenByParent.remove(parentKey);
        } else {
            managedChildrenByParent.put(parentKey, desired);
        }

        if (changed) {
            recalculateParentSafely(pm, parent);
            recalculateOnlinePlayers();
        }
        return desired.size();
    }

    /**
     * 获取当前由本注册器挂载到指定父权限下的动态子权限只读快照。
     */
    @NotNull
    public synchronized Set<String> getManagedChildren(@NotNull String parentPermission) {
        String normalized = normalizeName(parentPermission);
        if (normalized == null) {
            return Collections.emptySet();
        }
        Set<String> children = managedChildrenByParent.get(keyOf(normalized));
        if (children == null || children.isEmpty()) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<String>(children));
    }

    /**
     * 清理本注册器动态创建的全部权限节点与父子挂载关系（推荐在 {@code onDisable} 调用；{@code YLib.shutdown()} 会自动调用）。
     */
    public synchronized void unregisterAll() {
        PluginManager pm = resolvePluginManager();
        if (pm != null) {
            // 先把挂在外部父权限上的动态子节点摘除，避免残留
            for (Map.Entry<String, Set<String>> entry : managedChildrenByParent.entrySet()) {
                String parentKey = entry.getKey();
                if (!ownedPermissions.containsKey(parentKey)) {
                    Permission externalParent = findPermissionIgnoreCase(pm, parentKey);
                    if (externalParent != null) {
                        boolean modified = false;
                        for (String child : entry.getValue()) {
                            if (externalParent.getChildren().remove(child) != null) {
                                modified = true;
                            }
                        }
                        if (modified) {
                            recalculateParentSafely(pm, externalParent);
                        }
                    }
                }
            }
            for (String ownedName : new ArrayList<String>(ownedPermissions.values())) {
                Permission perm = pm.getPermission(ownedName);
                if (perm != null) {
                    pm.removePermission(perm);
                }
            }
        }
        managedChildrenByParent.clear();
        ownedPermissions.clear();
    }

    private boolean isReferencedByOtherParent(@NotNull String excludedParentKey, @NotNull String childKey) {
        for (Map.Entry<String, Set<String>> entry : managedChildrenByParent.entrySet()) {
            if (entry.getKey().equals(excludedParentKey)) {
                continue;
            }
            for (String child : entry.getValue()) {
                if (keyOf(child).equals(childKey)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private Permission findPermissionIgnoreCase(@NotNull PluginManager pm, @NotNull String lowerKey) {
        Permission direct = pm.getPermission(lowerKey);
        if (direct != null) {
            return direct;
        }
        Set<Permission> all = pm.getPermissions();
        if (all == null) {
            return null;
        }
        for (Permission p : all) {
            if (p != null && keyOf(p.getName()).equals(lowerKey)) {
                return p;
            }
        }
        return null;
    }

    private static void recalculateParentSafely(@NotNull PluginManager pm, @NotNull Permission parent) {
        try {
            if (Bukkit.getServer() != null) {
                parent.recalculatePermissibles();
            } else {
                pm.recalculatePermissionDefaults(parent);
            }
        } catch (Throwable ignored) {
        }
    }

    private void recalculateOnlinePlayers() {
        Server server = resolveServer();
        if (server == null) {
            return;
        }
        Collection<? extends Player> raw = server.getOnlinePlayers();
        if (raw == null || raw.isEmpty()) {
            return;
        }
        List<Player> online = new ArrayList<Player>(raw);
        UniversalScheduler scheduler = resolveScheduler();
        if (scheduler != null && scheduler.isFolia()) {
            if (!plugin.isEnabled()) {
                return;
            }
            for (final Player player : online) {
                try {
                    scheduler.runTask(plugin, player, new Runnable() {
                        @Override
                        public void run() {
                            if (player.isOnline()) {
                                player.recalculatePermissions();
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        for (Player player : online) {
            try {
                player.recalculatePermissions();
            } catch (Throwable ignored) {
            }
        }
    }

    @Nullable
    private Server resolveServer() {
        if (serverOverride != null) {
            return serverOverride;
        }
        try {
            return plugin.getServer();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private PluginManager resolvePluginManager() {
        Server server = resolveServer();
        return server == null ? null : server.getPluginManager();
    }

    @Nullable
    private UniversalScheduler resolveScheduler() {
        if (schedulerSupplier == null) {
            return null;
        }
        try {
            return schedulerSupplier.get();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static String normalizeName(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @NotNull
    private static String keyOf(@NotNull String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
