package cn.yvmou.ylib.module;

import cn.yvmou.ylib.bossbar.BossBarService;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Supplier;

/**
 * {@link ModuleManager} 默认实现（支持声明式模块依赖拓扑启停、环检测与异常隔离）。
 */
public final class ModuleManagerImpl implements ModuleManager {

    private final Plugin plugin;
    private final Logger logger;
    private final CommandManager commandManager;
    private final Supplier<UniversalScheduler> schedulerSupplier;
    private final Supplier<RespawnService> respawnServiceSupplier;
    private final Supplier<BossBarService> bossBarServiceSupplier;
    private final boolean defaultEnabled;

    private final Map<String, PluginModule> modules = new LinkedHashMap<String, PluginModule>();
    private final Map<String, ModuleContextImpl> activeContexts = new LinkedHashMap<String, ModuleContextImpl>();

    public ModuleManagerImpl(
            @NotNull Plugin plugin,
            @NotNull Logger logger,
            @NotNull CommandManager commandManager,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @NotNull Supplier<RespawnService> respawnServiceSupplier,
            @NotNull Supplier<BossBarService> bossBarServiceSupplier,
            boolean defaultEnabled
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.commandManager = Objects.requireNonNull(commandManager, "commandManager");
        this.schedulerSupplier = Objects.requireNonNull(schedulerSupplier, "schedulerSupplier");
        this.respawnServiceSupplier = Objects.requireNonNull(respawnServiceSupplier, "respawnServiceSupplier");
        this.bossBarServiceSupplier = Objects.requireNonNull(bossBarServiceSupplier, "bossBarServiceSupplier");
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

        List<String> toEnable = new ArrayList<String>();
        List<String> toDisable = new ArrayList<String>();
        for (PluginModule module : modules.values()) {
            Boolean configured = normalized.get(module.getId());
            boolean shouldEnable = configured != null ? configured : defaultEnabled;
            if (shouldEnable) {
                toEnable.add(module.getId());
            } else {
                toDisable.add(module.getId());
            }
        }

        // 先按逆拓扑顺序停用需关闭的模块（确保被依赖模块后停用）
        List<String> disableTopo = resolveBestEffortOrder(toDisable);
        for (int i = disableTopo.size() - 1; i >= 0; i--) {
            String id = disableTopo.get(i);
            PluginModule module = modules.get(id);
            if (module == null) {
                continue;
            }
            if (module.isEnabled() || activeContexts.containsKey(id)) {
                disableModule(id);
            } else if (module.getState() == ModuleState.REGISTERED) {
                module.updateState(ModuleState.DISABLED, null);
            }
        }

        // 再按拓扑顺序启用需开启的模块
        enableInTopologicalOrder(toEnable, true);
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

        String depError = validateSingleEnableDependencies(module);
        if (depError != null) {
            IllegalStateException ex = new IllegalStateException(depError);
            logger.error("Failed to enable module '{}': {}", module.getId(), depError);
            module.updateState(ModuleState.FAILED, ex);
            return false;
        }

        ModuleContextImpl context = new ModuleContextImpl(
                module.getId(),
                plugin,
                logger,
                commandManager,
                schedulerSupplier,
                respawnServiceSupplier,
                bossBarServiceSupplier
        );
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
        List<String> enabledDependents = findEnabledDependents(module.getId());
        if (!enabledDependents.isEmpty()) {
            logger.warn("Disabling module '{}' while dependent modules are still enabled: {}",
                    module.getId(), enabledDependents);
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
        List<String> enabledIds = new ArrayList<String>();
        for (PluginModule module : modules.values()) {
            if (module.isEnabled()) {
                enabledIds.add(module.getId());
            }
        }
        for (String id : resolveBestEffortOrder(enabledIds)) {
            if (isEnabled(id)) {
                reloadModule(id);
            }
        }
    }

    @Override
    @NotNull
    public synchronized List<String> resolveEnableOrder() {
        TopologicalPlan plan = computeTopologicalPlan(modules.keySet(), false);
        if (!plan.errors.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            int idx = 0;
            for (String msg : plan.errors.values()) {
                if (idx++ > 0) {
                    sb.append("; ");
                }
                sb.append(msg);
            }
            throw new IllegalStateException(sb.toString());
        }
        return Collections.unmodifiableList(plan.ordered);
    }

    @Override
    public synchronized void enableAll() {
        enableInTopologicalOrder(new ArrayList<String>(modules.keySet()), false);
    }

    @Override
    public synchronized void disableAll() {
        List<String> activeIds = new ArrayList<String>();
        for (PluginModule module : modules.values()) {
            if (module.isEnabled() || activeContexts.containsKey(module.getId())) {
                activeIds.add(module.getId());
            }
        }
        List<String> topo = resolveBestEffortOrder(activeIds);
        for (int i = topo.size() - 1; i >= 0; i--) {
            String id = topo.get(i);
            PluginModule module = modules.get(id);
            if (module != null && (module.isEnabled() || activeContexts.containsKey(id))) {
                disableModule(id);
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

    // ========== 依赖解析与拓扑排序 ==========

    private void enableInTopologicalOrder(@NotNull Collection<String> targets, boolean allowAlreadyEnabledOutside) {
        TopologicalPlan plan = computeTopologicalPlan(targets, allowAlreadyEnabledOutside);
        for (Map.Entry<String, String> err : plan.errors.entrySet()) {
            PluginModule module = modules.get(err.getKey());
            if (module != null) {
                logger.error("Failed to enable module '{}': {}", err.getKey(), err.getValue());
                module.updateState(ModuleState.FAILED, new IllegalStateException(err.getValue()));
            }
        }
        for (String id : plan.ordered) {
            enableModule(id);
        }
    }

    @Nullable
    private String validateSingleEnableDependencies(@NotNull PluginModule module) {
        String id = module.getId();
        List<String> deps = normalizedDependencies(module);
        for (String dep : deps) {
            if (dep.equals(id)) {
                return "Cyclic module dependency detected: " + id + " -> " + id;
            }
            if (!modules.containsKey(dep)) {
                return "Missing dependency '" + dep + "' required by module '" + id + "'";
            }
        }
        String cycle = findCyclePath(id);
        if (cycle != null) {
            return "Cyclic module dependency detected: " + cycle;
        }
        for (String dep : deps) {
            PluginModule depModule = modules.get(dep);
            if (depModule == null || !depModule.isEnabled()) {
                return "Dependency '" + dep + "' of module '" + id + "' is not enabled";
            }
        }
        return null;
    }

    /**
     * 计算目标集合的拓扑启用顺序，保留注册顺序作为无约束节点间的稳定次序，并收集缺失/未启用/循环依赖诊断。
     */
    @NotNull
    private TopologicalPlan computeTopologicalPlan(
            @NotNull Collection<String> targetIds,
            boolean allowAlreadyEnabledOutside
    ) {
        final Map<String, Integer> regIndex = registrationIndexMap();
        Set<String> targetSet = new LinkedHashSet<String>();
        for (String id : targetIds) {
            String norm = normalizeId(id);
            if (modules.containsKey(norm)) {
                targetSet.add(norm);
            }
        }

        Map<String, String> errors = new LinkedHashMap<String, String>();
        Map<String, Integer> inDegree = new HashMap<String, Integer>();
        Map<String, List<String>> dependents = new HashMap<String, List<String>>();

        for (String id : targetSet) {
            inDegree.put(id, 0);
            dependents.put(id, new ArrayList<String>());
        }

        for (String id : targetSet) {
            PluginModule module = modules.get(id);
            List<String> deps = normalizedDependencies(module);
            for (String dep : deps) {
                if (dep.equals(id)) {
                    errors.put(id, "Cyclic module dependency detected: " + id + " -> " + id);
                    break;
                }
                if (!modules.containsKey(dep)) {
                    errors.put(id, "Missing dependency '" + dep + "' required by module '" + id + "'");
                    break;
                }
                if (!targetSet.contains(dep)) {
                    PluginModule depMod = modules.get(dep);
                    if (!allowAlreadyEnabledOutside || depMod == null || !depMod.isEnabled()) {
                        errors.put(id, "Dependency '" + dep + "' of module '" + id + "' is not enabled");
                        break;
                    }
                    continue;
                }
                dependents.get(dep).add(id);
                inDegree.put(id, inDegree.get(id) + 1);
            }
        }

        PriorityQueue<String> ready = new PriorityQueue<String>(new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Integer.compare(regIndex.get(a), regIndex.get(b));
            }
        });

        for (String id : targetSet) {
            if (!errors.containsKey(id) && inDegree.get(id) == 0) {
                ready.add(id);
            }
        }

        List<String> ordered = new ArrayList<String>(targetSet.size());
        Set<String> placed = new HashSet<String>();
        while (!ready.isEmpty()) {
            String current = ready.poll();
            ordered.add(current);
            placed.add(current);
            for (String dependent : dependents.get(current)) {
                if (errors.containsKey(dependent)) {
                    continue;
                }
                int next = inDegree.get(dependent) - 1;
                inDegree.put(dependent, next);
                if (next == 0) {
                    ready.add(dependent);
                }
            }
        }

        // 未进入 ordered 的节点必然处于依赖环中，或传递依赖了失败/缺失/环节点
        for (String id : targetSet) {
            if (placed.contains(id) || errors.containsKey(id)) {
                continue;
            }
            String cycle = findCyclePath(id);
            if (cycle != null) {
                errors.put(id, "Cyclic module dependency detected: " + cycle);
            } else {
                String blockedBy = findBlockedDependency(id, placed, errors);
                if (blockedBy != null) {
                    errors.put(id, "Dependency '" + blockedBy + "' of module '" + id + "' cannot be satisfied");
                } else {
                    errors.put(id, "Unsatisfied dependency chain for module '" + id + "'");
                }
            }
        }

        return new TopologicalPlan(ordered, errors);
    }

    /**
     * 尽力拓扑排序（供 {@link #disableAll()} 与 {@link #reloadAll()} 使用）：
     * 仅考虑目标集合内部的有效依赖边；若出现意外环路则按注册顺序兜底，保证不漏停任何模块。
     */
    @NotNull
    private List<String> resolveBestEffortOrder(@NotNull Collection<String> targetIds) {
        final Map<String, Integer> regIndex = registrationIndexMap();
        Set<String> targetSet = new LinkedHashSet<String>();
        for (String id : targetIds) {
            String norm = normalizeId(id);
            if (modules.containsKey(norm)) {
                targetSet.add(norm);
            }
        }

        Map<String, Integer> inDegree = new HashMap<String, Integer>();
        Map<String, List<String>> dependents = new HashMap<String, List<String>>();
        for (String id : targetSet) {
            inDegree.put(id, 0);
            dependents.put(id, new ArrayList<String>());
        }

        for (String id : targetSet) {
            for (String dep : normalizedDependencies(modules.get(id))) {
                if (!dep.equals(id) && targetSet.contains(dep)) {
                    dependents.get(dep).add(id);
                    inDegree.put(id, inDegree.get(id) + 1);
                }
            }
        }

        PriorityQueue<String> ready = new PriorityQueue<String>(new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Integer.compare(regIndex.get(a), regIndex.get(b));
            }
        });
        for (String id : targetSet) {
            if (inDegree.get(id) == 0) {
                ready.add(id);
            }
        }

        List<String> ordered = new ArrayList<String>(targetSet.size());
        Set<String> placed = new HashSet<String>();
        while (!ready.isEmpty()) {
            String current = ready.poll();
            ordered.add(current);
            placed.add(current);
            for (String dep : dependents.get(current)) {
                int next = inDegree.get(dep) - 1;
                inDegree.put(dep, next);
                if (next == 0) {
                    ready.add(dep);
                }
            }
        }
        // 兜底：若存在环，将剩余节点按注册顺序追加，确保 disableAll/reloadAll 覆盖全部目标
        for (String id : targetSet) {
            if (!placed.contains(id)) {
                ordered.add(id);
            }
        }
        return ordered;
    }

    @Nullable
    private String findCyclePath(@NotNull String startId) {
        List<String> stack = new ArrayList<String>();
        Map<String, Integer> indexInStack = new HashMap<String, Integer>();
        Set<String> visited = new HashSet<String>();
        return dfsCycle(startId, stack, indexInStack, visited);
    }

    @Nullable
    private String dfsCycle(
            @NotNull String current,
            @NotNull List<String> stack,
            @NotNull Map<String, Integer> indexInStack,
            @NotNull Set<String> visited
    ) {
        PluginModule module = modules.get(current);
        if (module == null) {
            return null;
        }
        indexInStack.put(current, stack.size());
        stack.add(current);
        for (String dep : normalizedDependencies(module)) {
            Integer cycleStart = indexInStack.get(dep);
            if (cycleStart != null) {
                StringBuilder sb = new StringBuilder();
                for (int i = cycleStart; i < stack.size(); i++) {
                    sb.append(stack.get(i)).append(" -> ");
                }
                sb.append(dep);
                return sb.toString();
            }
            if (!visited.contains(dep) && modules.containsKey(dep)) {
                String found = dfsCycle(dep, stack, indexInStack, visited);
                if (found != null) {
                    return found;
                }
            }
        }
        stack.remove(stack.size() - 1);
        indexInStack.remove(current);
        visited.add(current);
        return null;
    }

    @Nullable
    private String findBlockedDependency(
            @NotNull String id,
            @NotNull Set<String> placed,
            @NotNull Map<String, String> errors
    ) {
        PluginModule module = modules.get(id);
        if (module == null) {
            return null;
        }
        for (String dep : normalizedDependencies(module)) {
            if (errors.containsKey(dep) || !placed.contains(dep)) {
                return dep;
            }
        }
        return null;
    }

    @NotNull
    private List<String> findEnabledDependents(@NotNull String targetId) {
        List<String> list = new ArrayList<String>();
        for (PluginModule candidate : modules.values()) {
            if (!candidate.isEnabled() || candidate.getId().equals(targetId)) {
                continue;
            }
            if (normalizedDependencies(candidate).contains(targetId)) {
                list.add(candidate.getId());
            }
        }
        return list;
    }

    @NotNull
    private Map<String, Integer> registrationIndexMap() {
        Map<String, Integer> map = new HashMap<String, Integer>();
        int idx = 0;
        for (String key : modules.keySet()) {
            map.put(key, idx++);
        }
        return map;
    }

    @NotNull
    private static List<String> normalizedDependencies(@Nullable PluginModule module) {
        if (module == null) {
            return Collections.emptyList();
        }
        Set<String> raw = module.dependencies();
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> dedup = new LinkedHashSet<String>();
        for (String dep : raw) {
            String norm = normalizeId(dep);
            if (!norm.isEmpty()) {
                dedup.add(norm);
            }
        }
        return new ArrayList<String>(dedup);
    }

    private static String normalizeId(@Nullable String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }

    private static final class TopologicalPlan {
        final List<String> ordered;
        final Map<String, String> errors;

        TopologicalPlan(@NotNull List<String> ordered, @NotNull Map<String, String> errors) {
            this.ordered = ordered;
            this.errors = errors;
        }
    }
}
