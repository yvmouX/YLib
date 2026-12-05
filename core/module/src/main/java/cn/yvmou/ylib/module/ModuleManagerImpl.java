package cn.yvmou.ylib.module;

import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * {@link ModuleManager} 默认实现。
 */
public final class ModuleManagerImpl implements ModuleManager {

    private final Plugin plugin;
    private final Logger logger;
    private final CommandManager commandManager;
    private final Supplier<UniversalScheduler> schedulerSupplier;
    private final Supplier<RespawnService> respawnServiceSupplier;
    private final boolean defaultEnabled;

    private final Map<String, PluginModule> modules = new LinkedHashMap<String, PluginModule>();
    private final Map<String, ModuleContextImpl> activeContexts = new LinkedHashMap<String, ModuleContextImpl>();

    public ModuleManagerImpl(
            @NotNull Plugin plugin,
            @NotNull Logger logger,
            @NotNull CommandManager commandManager,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @NotNull Supplier<RespawnService> respawnServiceSupplier,
            boolean defaultEnabled
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.commandManager = Objects.requireNonNull(commandManager, "commandManager");
        this.schedulerSupplier = Objects.requireNonNull(schedulerSupplier, "schedulerSupplier");
        this.respawnServiceSupplier = Objects.requireNonNull(respawnServiceSupplier, "respawnServiceSupplier");
        this.defaultEnabled = defaultEnabled;
    }

    @Override
    public boolean isDefaultEnabled() {
        return defaultEnabled;
    }

    @Override
    public synchronized void register(@NotNull PluginModule module) {
        Objects.requireNonNull(module, "module");
        String id = module.getId();
        if (modules.containsKey(id)) {
            throw new IllegalArgumentException("Module already registered: " + id);
        }
        modules.put(id, module);
        module.updateState(ModuleState.REGISTERED, null);
    }

    @Override
    public synchronized void applyConfig(@NotNull Map<String, Boolean> enabledMap) {
        Objects.requireNonNull(enabledMap, "enabledMap");
        Map<String, Boolean> normalized = new LinkedHashMap<String, Boolean>();
        for (Map.Entry<String, Boolean> entry : enabledMap.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                normalized.put(normalizeId(entry.getKey()), entry.getValue());
            }
        }
        for (PluginModule module : modules.values()) {
            Boolean configured = normalized.get(module.getId());
            boolean shouldEnable = configured != null ? configured : defaultEnabled;
            if (shouldEnable) {
                enableModule(module.getId());
            } else {
                if (module.isEnabled()) {
                    disableModule(module.getId());
                } else if (module.getState() == ModuleState.REGISTERED) {
                    module.updateState(ModuleState.DISABLED, null);
                }
            }
        }
    }

    @Override
    public synchronized boolean enableModule(@NotNull String id) {
        PluginModule module = modules.get(normalizeId(id));
        if (module == null) {
            logger.warn("Cannot enable unknown module: {}", id);
            return false;
        }
        if (module.isEnabled()) {
            return true;
        }
        ModuleContextImpl context = new ModuleContextImpl(
                module.getId(), plugin, logger, commandManager, schedulerSupplier, respawnServiceSupplier);
        module.attachContext(context);
        try {
            module.invokeEnable(context);
            activeContexts.put(module.getId(), context);
            module.updateState(ModuleState.ENABLED, null);
            logger.info("Enabled module: {} ({})", module.getId(), module.getDisplayName());
            return true;
        } catch (Throwable ex) {
            logger.error(ex, "Failed to enable module '{}': {}", module.getId(), ex.getMessage());
            try {
                module.invokeDisable();
            } catch (Throwable ignored) {
            }
            context.cleanup();
            module.attachContext(null);
            activeContexts.remove(module.getId());
            module.updateState(ModuleState.FAILED, ex);
            return false;
        }
    }

    @Override
    public synchronized boolean disableModule(@NotNull String id) {
        PluginModule module = modules.get(normalizeId(id));
        if (module == null) {
            return false;
        }
        ModuleContextImpl context = activeContexts.remove(module.getId());
        boolean wasEnabled = module.isEnabled();
        if (!wasEnabled && context == null) {
            if (module.getState() == ModuleState.REGISTERED) {
                module.updateState(ModuleState.DISABLED, null);
            }
            return false;
        }
        try {
            module.invokeDisable();
        } catch (Throwable ex) {
            logger.error(ex, "Error during onDisable of module '{}': {}", module.getId(), ex.getMessage());
        }
        if (context != null) {
            context.cleanup();
        }
        module.attachContext(null);
        module.updateState(ModuleState.DISABLED, null);
        logger.info("Disabled module: {} ({})", module.getId(), module.getDisplayName());
        return wasEnabled;
    }

    @Override
    public synchronized boolean reloadModule(@NotNull String id) {
        PluginModule module = modules.get(normalizeId(id));
        if (module == null || !module.isEnabled()) {
            return false;
        }
        try {
            module.invokeReload();
            module.updateState(ModuleState.ENABLED, null);
            logger.info("Reloaded module: {}", module.getId());
            return true;
        } catch (Throwable ex) {
            logger.error(ex, "Failed to reload module '{}': {}", module.getId(), ex.getMessage());
            module.updateState(ModuleState.ENABLED, ex);
            return false;
        }
    }

    @Override
    public synchronized void reloadAll() {
        for (PluginModule module : new ArrayList<PluginModule>(modules.values())) {
            if (module.isEnabled()) {
                reloadModule(module.getId());
            }
        }
    }

    @Override
    public synchronized void enableAll() {
        for (PluginModule module : new ArrayList<PluginModule>(modules.values())) {
            enableModule(module.getId());
        }
    }

    @Override
    public synchronized void disableAll() {
        List<PluginModule> list = new ArrayList<PluginModule>(modules.values());
        for (int i = list.size() - 1; i >= 0; i--) {
            PluginModule module = list.get(i);
            if (module.isEnabled() || activeContexts.containsKey(module.getId())) {
                disableModule(module.getId());
            }
        }
    }

    @Override
    @NotNull
    public synchronized Optional<PluginModule> getModule(@NotNull String id) {
        return Optional.ofNullable(modules.get(normalizeId(id)));
    }

    @Override
    @NotNull
    public synchronized <T extends PluginModule> Optional<T> getModule(@NotNull Class<T> type) {
        Objects.requireNonNull(type, "type");
        for (PluginModule module : modules.values()) {
            if (type.isInstance(module)) {
                return Optional.of(type.cast(module));
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized boolean isEnabled(@NotNull String id) {
        PluginModule module = modules.get(normalizeId(id));
        return module != null && module.isEnabled();
    }

    @Override
    @Nullable
    public synchronized ModuleState getState(@NotNull String id) {
        PluginModule module = modules.get(normalizeId(id));
        return module == null ? null : module.getState();
    }

    @Override
    @NotNull
    public synchronized Collection<PluginModule> getModules() {
        return Collections.unmodifiableList(new ArrayList<PluginModule>(modules.values()));
    }

    @Override
    @NotNull
    public synchronized Set<String> getModuleIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(modules.keySet()));
    }

    @Override
    @NotNull
    public synchronized Collection<PluginModule> getEnabledModules() {
        List<PluginModule> enabled = new ArrayList<PluginModule>();
        for (PluginModule module : modules.values()) {
            if (module.isEnabled()) {
                enabled.add(module);
            }
        }
        return Collections.unmodifiableList(enabled);
    }

    private static String normalizeId(@Nullable String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }
}
