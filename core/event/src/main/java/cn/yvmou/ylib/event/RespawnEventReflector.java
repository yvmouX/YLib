package cn.yvmou.ylib.event;

import cn.yvmou.ylib.scheduler.TestScheduler;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 零外部编译依赖的重生事件与玩家重生点反射访问器。
 * <p>
 * 按具体事件类与玩家实现类缓存 {@link Method}，避免每次事件触发重复反射查找；
 * 同时保证对 Folia / Canvas 读取玩家绑定重生点时优先走不触发同步区块加载的 API
 * （{@code Player#getRespawnLocation(false)} / {@code getPotentialRespawnLocation()}）。
 * </p>
 */
final class RespawnEventReflector {

    static final String CANVAS_RESPAWN_EVENT = "io.canvasmc.canvas.event.PlayerRespawnAsyncEvent";
    static final String CANVAS_POST_RESPAWN_EVENT = "io.canvasmc.canvas.event.PlayerPostRespawnAsyncEvent";
    static final String PAPER_POST_RESPAWN_EVENT = "com.destroystokyo.paper.event.player.PlayerPostRespawnEvent";

    @Nullable
    private static final Method BUKKIT_IS_OWNED_BY_CURRENT_REGION_ENTITY =
            findStaticMethod(Bukkit.class, "isOwnedByCurrentRegion", Entity.class);

    private final ConcurrentHashMap<Class<?>, EventMeta> eventMetaCache =
            new ConcurrentHashMap<Class<?>, EventMeta>();
    private final ConcurrentHashMap<Class<?>, PlayerRespawnGetter> playerRespawnGetterCache =
            new ConcurrentHashMap<Class<?>, PlayerRespawnGetter>();

    @NotNull
    EventMeta metaFor(@NotNull Class<?> eventClass) {
        EventMeta cached = eventMetaCache.get(eventClass);
        if (cached != null) {
            return cached;
        }
        EventMeta created = EventMeta.inspect(eventClass);
        EventMeta existing = eventMetaCache.putIfAbsent(eventClass, created);
        return existing != null ? existing : created;
    }

    /**
     * 区域安全地读取玩家当前绑定的床/重生锚位置（绝不在 Folia/Canvas 上触发同步加载远端区块）。
     */
    @Nullable
    Location readConfiguredRespawnLocation(@NotNull Player player) {
        Class<?> clazz = player.getClass();
        PlayerRespawnGetter getter = playerRespawnGetterCache.get(clazz);
        if (getter == null) {
            getter = PlayerRespawnGetter.inspect(clazz);
            PlayerRespawnGetter existing = playerRespawnGetterCache.putIfAbsent(clazz, getter);
            if (existing != null) {
                getter = existing;
            }
        }
        return getter.read(player);
    }

    /**
     * 判断当前线程是否可直接安全操作指定玩家（Paper/Spigot 为主线程；Folia/Canvas 为该玩家的实体区域线程）。
     */
    boolean isOnEntityThread(@NotNull UniversalScheduler scheduler, @NotNull Player player) {
        if (scheduler.isFolia() && !(scheduler instanceof TestScheduler) && BUKKIT_IS_OWNED_BY_CURRENT_REGION_ENTITY != null) {
            try {
                if (Bukkit.getServer() != null) {
                    Object owned = BUKKIT_IS_OWNED_BY_CURRENT_REGION_ENTITY.invoke(null, player);
                    if (owned instanceof Boolean) {
                        return ((Boolean) owned).booleanValue();
                    }
                }
            } catch (Throwable ignored) {
                // 回退到基于坐标的区域检查
            }
        }
        Location loc = safePlayerLocation(player);
        if (loc != null && loc.getWorld() != null) {
            try {
                return scheduler.isOwnedByCurrentRegion(loc);
            } catch (Throwable ignored) {
                return false;
            }
        }
        if (!scheduler.isFolia()) {
            try {
                return scheduler.isGlobalTickThread();
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    @Nullable
    static Location safePlayerLocation(@NotNull Player player) {
        try {
            Location loc = player.getLocation();
            return loc != null ? loc.clone() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    static Location cloneOrNull(@Nullable Location location) {
        return location == null ? null : location.clone();
    }

    @Nullable
    private static Method findPublicMethod(@NotNull Class<?> clazz, @NotNull String name, Class<?>... params) {
        try {
            Method m = clazz.getMethod(name, params);
            ensureAccessible(m);
            return m;
        } catch (NoSuchMethodException ignored) {
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static Method findStaticMethod(@NotNull Class<?> clazz, @NotNull String name, Class<?>... params) {
        Method m = findPublicMethod(clazz, name, params);
        if (m != null && Modifier.isStatic(m.getModifiers())) {
            return m;
        }
        return null;
    }

    private static void ensureAccessible(@NotNull Method method) {
        if (!Modifier.isPublic(method.getModifiers())
                || !Modifier.isPublic(method.getDeclaringClass().getModifiers())) {
            try {
                method.setAccessible(true);
            } catch (Throwable ignored) {
            }
        }
    }

    static final class EventMeta {
        private final boolean isPlayerEvent;
        @Nullable
        private final Method getPlayerMethod;
        @Nullable
        private final Method getRespawnLocationMethod;
        @Nullable
        private final Method setRespawnLocationMethod;
        @Nullable
        private final Method isBedSpawnMethod;
        @Nullable
        private final Method isAnchorSpawnMethod;
        @Nullable
        private final Method isMissingRespawnBlockMethod;
        @Nullable
        private final Method getRespawnReasonMethod;

        private EventMeta(
                boolean isPlayerEvent,
                @Nullable Method getPlayerMethod,
                @Nullable Method getRespawnLocationMethod,
                @Nullable Method setRespawnLocationMethod,
                @Nullable Method isBedSpawnMethod,
                @Nullable Method isAnchorSpawnMethod,
                @Nullable Method isMissingRespawnBlockMethod,
                @Nullable Method getRespawnReasonMethod
        ) {
            this.isPlayerEvent = isPlayerEvent;
            this.getPlayerMethod = getPlayerMethod;
            this.getRespawnLocationMethod = getRespawnLocationMethod;
            this.setRespawnLocationMethod = setRespawnLocationMethod;
            this.isBedSpawnMethod = isBedSpawnMethod;
            this.isAnchorSpawnMethod = isAnchorSpawnMethod;
            this.isMissingRespawnBlockMethod = isMissingRespawnBlockMethod;
            this.getRespawnReasonMethod = getRespawnReasonMethod;
        }

        @NotNull
        static EventMeta inspect(@NotNull Class<?> eventClass) {
            boolean playerEvent = PlayerEvent.class.isAssignableFrom(eventClass);
            Method getPlayer = playerEvent ? null : findPublicMethod(eventClass, "getPlayer");
            Method getLoc = findPublicMethod(eventClass, "getRespawnLocation");
            if (getLoc == null) {
                // 兼容早期 Paper 1.16–1.19 的 PlayerPostRespawnEvent#getRespawnedLocation()
                getLoc = findPublicMethod(eventClass, "getRespawnedLocation");
            }
            Method setLoc = findPublicMethod(eventClass, "setRespawnLocation", Location.class);
            Method bed = findPublicMethod(eventClass, "isBedSpawn");
            Method anchor = findPublicMethod(eventClass, "isAnchorSpawn");
            Method missing = findPublicMethod(eventClass, "isMissingRespawnBlock");
            Method reason = findPublicMethod(eventClass, "getRespawnReason");
            return new EventMeta(playerEvent, getPlayer, getLoc, setLoc, bed, anchor, missing, reason);
        }

        boolean canSetRespawnLocation() {
            return setRespawnLocationMethod != null;
        }

        @Nullable
        Player getPlayer(@NotNull Event event) {
            if (isPlayerEvent) {
                return ((PlayerEvent) event).getPlayer();
            }
            if (getPlayerMethod == null) {
                return null;
            }
            Object result = invokeQuietly(getPlayerMethod, event);
            return result instanceof Player ? (Player) result : null;
        }

        @Nullable
        Location getRespawnLocation(@NotNull Event event) {
            if (getRespawnLocationMethod == null) {
                return null;
            }
            Object result = invokeQuietly(getRespawnLocationMethod, event);
            return result instanceof Location ? ((Location) result).clone() : null;
        }

        void setRespawnLocation(@NotNull Event event, @NotNull Location location) {
            if (setRespawnLocationMethod == null) {
                throw new UnsupportedOperationException("Event " + event.getClass().getName() + " does not support setRespawnLocation");
            }
            try {
                setRespawnLocationMethod.invoke(event, location.clone());
            } catch (InvocationTargetException ex) {
                Throwable cause = ex.getTargetException();
                if (cause instanceof RuntimeException) {
                    throw (RuntimeException) cause;
                }
                throw new IllegalStateException("Failed to invoke setRespawnLocation on " + event.getClass().getName(), cause);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("Cannot access setRespawnLocation on " + event.getClass().getName(), ex);
            }
        }

        boolean isBedSpawn(@NotNull Event event) {
            return invokeBoolean(isBedSpawnMethod, event);
        }

        boolean isAnchorSpawn(@NotNull Event event) {
            return invokeBoolean(isAnchorSpawnMethod, event);
        }

        boolean isMissingRespawnBlock(@NotNull Event event) {
            return invokeBoolean(isMissingRespawnBlockMethod, event);
        }

        @Nullable
        PlayerRespawnEvent.RespawnReason getRespawnReason(@NotNull Event event) {
            if (getRespawnReasonMethod == null) {
                return null;
            }
            Object result = invokeQuietly(getRespawnReasonMethod, event);
            return result instanceof PlayerRespawnEvent.RespawnReason
                    ? (PlayerRespawnEvent.RespawnReason) result
                    : null;
        }

        private static boolean invokeBoolean(@Nullable Method method, @NotNull Event event) {
            if (method == null) {
                return false;
            }
            Object result = invokeQuietly(method, event);
            return Boolean.TRUE.equals(result);
        }

        @Nullable
        private static Object invokeQuietly(@NotNull Method method, @NotNull Object target) {
            try {
                return method.invoke(target);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private static final class PlayerRespawnGetter {
        @Nullable
        private final Method getRespawnLocationWithFlag;
        @Nullable
        private final Method getPotentialRespawnLocation;
        @Nullable
        private final Method getPotentialBedLocation;
        @Nullable
        private final Method getRespawnLocationNoArg;

        private PlayerRespawnGetter(
                @Nullable Method getRespawnLocationWithFlag,
                @Nullable Method getPotentialRespawnLocation,
                @Nullable Method getPotentialBedLocation,
                @Nullable Method getRespawnLocationNoArg
        ) {
            this.getRespawnLocationWithFlag = getRespawnLocationWithFlag;
            this.getPotentialRespawnLocation = getPotentialRespawnLocation;
            this.getPotentialBedLocation = getPotentialBedLocation;
            this.getRespawnLocationNoArg = getRespawnLocationNoArg;
        }

        @NotNull
        static PlayerRespawnGetter inspect(@NotNull Class<?> playerClass) {
            return new PlayerRespawnGetter(
                    findPublicMethod(playerClass, "getRespawnLocation", boolean.class),
                    findPublicMethod(playerClass, "getPotentialRespawnLocation"),
                    findPublicMethod(playerClass, "getPotentialBedLocation"),
                    findPublicMethod(playerClass, "getRespawnLocation")
            );
        }

        @Nullable
        Location read(@NotNull Player player) {
            // 1) Folia / Paper 1.21+ / 26.x: getRespawnLocation(false) —— 绝不触发同步加载远端区块
            if (getRespawnLocationWithFlag != null) {
                try {
                    Object res = getRespawnLocationWithFlag.invoke(player, Boolean.FALSE);
                    return res instanceof Location ? ((Location) res).clone() : null;
                } catch (Throwable ignored) {
                }
            }
            // 2) Paper / Folia 1.20.4–1.21.3: getPotentialRespawnLocation()
            if (getPotentialRespawnLocation != null) {
                try {
                    Object res = getPotentialRespawnLocation.invoke(player);
                    return res instanceof Location ? ((Location) res).clone() : null;
                } catch (Throwable ignored) {
                }
            }
            // 3) 早期 Paper / Folia: getPotentialBedLocation()
            if (getPotentialBedLocation != null) {
                try {
                    Object res = getPotentialBedLocation.invoke(player);
                    return res instanceof Location ? ((Location) res).clone() : null;
                } catch (Throwable ignored) {
                }
            }
            // 4) getRespawnLocation()
            if (getRespawnLocationNoArg != null) {
                try {
                    Object res = getRespawnLocationNoArg.invoke(player);
                    return res instanceof Location ? ((Location) res).clone() : null;
                } catch (Throwable ignored) {
                }
            }
            // 5) Spigot 1.19.4 回退: getBedSpawnLocation()
            try {
                @SuppressWarnings("deprecation")
                Location bed = player.getBedSpawnLocation();
                return bed != null ? bed.clone() : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}
