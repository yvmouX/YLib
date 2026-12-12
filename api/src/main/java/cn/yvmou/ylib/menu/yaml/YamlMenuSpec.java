package cn.yvmou.ylib.menu.yaml;

import cn.yvmou.ylib.menu.Interaction;
import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuContainerType;
import cn.yvmou.ylib.menu.MenuEventSpec;
import cn.yvmou.ylib.menu.MenuIconState;
import cn.yvmou.ylib.menu.action.ActionRouteMap;
import cn.yvmou.ylib.menu.condition.MenuCondition;
import cn.yvmou.ylib.menu.spi.MenuBackground;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 纯 YAML 菜单的不可变解析结果（由 {@link YamlMenuLoader} 产出，交给 {@link YamlMenuTemplate} 接入统一菜单引擎）。
 */
public final class YamlMenuSpec {

    private final String id;
    private final MenuContainerType containerType;
    private final List<String> titleFrames;
    private final String bedrockTitle;
    private final MenuBackground background;
    private final int titleUpdateTicks;
    private final int defaultUpdateTicks;
    private final List<String[]> layouts;
    private final Map<String, SymbolSpec> symbolSpecs;
    private final MenuEventSpec events;
    private final Map<String, String> defaultArgs;
    private final Interaction interaction;
    private final boolean delayedRefresh;
    private final long sessionTtl;
    private final Items filler;

    public YamlMenuSpec(String id,
                        MenuContainerType containerType,
                        List<String> titleFrames,
                        String bedrockTitle,
                        MenuBackground background,
                        int titleUpdateTicks,
                        int defaultUpdateTicks,
                        List<String[]> layouts,
                        Map<String, SymbolSpec> symbolSpecs,
                        MenuEventSpec events,
                        Map<String, String> defaultArgs,
                        Interaction interaction,
                        boolean delayedRefresh,
                        long sessionTtl,
                        Items filler) {
        this.id = id;
        this.containerType = containerType == null ? MenuContainerType.CHEST : containerType;
        this.titleFrames = titleFrames == null || titleFrames.isEmpty()
                ? Collections.singletonList("")
                : Collections.unmodifiableList(new ArrayList<String>(titleFrames));
        this.bedrockTitle = bedrockTitle;
        this.background = background;
        this.titleUpdateTicks = Math.max(0, titleUpdateTicks);
        this.defaultUpdateTicks = Math.max(0, defaultUpdateTicks);
        this.layouts = copyLayouts(layouts);
        this.symbolSpecs = symbolSpecs == null || symbolSpecs.isEmpty()
                ? Collections.<String, SymbolSpec>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, SymbolSpec>(symbolSpecs));
        this.events = events == null ? MenuEventSpec.EMPTY : events;
        this.defaultArgs = defaultArgs == null || defaultArgs.isEmpty()
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(defaultArgs));
        this.interaction = interaction == null ? Interaction.READ_ONLY : interaction;
        this.delayedRefresh = delayedRefresh;
        this.sessionTtl = sessionTtl <= 0L ? 1800L : sessionTtl;
        this.filler = filler;
    }

    private static List<String[]> copyLayouts(List<String[]> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        List<String[]> copy = new ArrayList<String[]>(raw.size());
        for (String[] page : raw) {
            if (page != null) {
                copy.add(page.clone());
            }
        }
        return Collections.unmodifiableList(copy);
    }

    public String id() {
        return id;
    }

    public MenuContainerType containerType() {
        return containerType;
    }

    /** 标题首帧（单标题场景下的常规标题）。 */
    public String title() {
        return titleFrames.isEmpty() ? "" : titleFrames.get(0);
    }

    public List<String> titleFrames() {
        return titleFrames;
    }

    public String bedrockTitle() {
        return bedrockTitle;
    }

    public MenuBackground background() {
        return background;
    }

    public int titleUpdateTicks() {
        return titleUpdateTicks;
    }

    public int defaultUpdateTicks() {
        return defaultUpdateTicks;
    }

    /** 返回多布局页的防御性拷贝列表。 */
    public List<String[]> layouts() {
        return copyLayouts(layouts);
    }

    public Map<String, SymbolSpec> symbolSpecs() {
        return symbolSpecs;
    }

    public MenuEventSpec events() {
        return events;
    }

    public Map<String, String> defaultArgs() {
        return defaultArgs;
    }

    public Interaction interaction() {
        return interaction;
    }

    public boolean delayedRefresh() {
        return delayedRefresh;
    }

    public long sessionTtl() {
        return sessionTtl;
    }

    public Items filler() {
        return filler;
    }

    /** 单个 YAML 符号的不可变定义。 */
    public static final class SymbolSpec {

        private final String symbol;
        private final String configKey;
        private final Items items;
        private final List<Items> frames;
        private final List<MenuIconState> conditionalIcons;
        private final ActionRouteMap actions;
        private final int updateTicks;
        private final List<Integer> directSlots;
        private final MenuCondition visibleCondition;

        public SymbolSpec(String symbol,
                          String configKey,
                          Items items,
                          List<Items> frames,
                          List<MenuIconState> conditionalIcons,
                          ActionRouteMap actions,
                          int updateTicks,
                          List<Integer> directSlots,
                          MenuCondition visibleCondition) {
            this.symbol = symbol;
            this.configKey = configKey == null ? symbol : configKey;
            this.items = items;
            this.frames = frames == null || frames.isEmpty()
                    ? Collections.<Items>emptyList()
                    : Collections.unmodifiableList(new ArrayList<Items>(frames));
            this.conditionalIcons = conditionalIcons == null || conditionalIcons.isEmpty()
                    ? Collections.<MenuIconState>emptyList()
                    : Collections.unmodifiableList(new ArrayList<MenuIconState>(conditionalIcons));
            this.actions = actions == null ? ActionRouteMap.EMPTY : actions;
            this.updateTicks = Math.max(0, updateTicks);
            this.directSlots = directSlots == null || directSlots.isEmpty()
                    ? Collections.<Integer>emptyList()
                    : Collections.unmodifiableList(new ArrayList<Integer>(directSlots));
            this.visibleCondition = visibleCondition;
        }

        public String symbol() {
            return symbol;
        }

        public String configKey() {
            return configKey;
        }

        public Items items() {
            return items;
        }

        public List<Items> frames() {
            return frames;
        }

        public List<MenuIconState> conditionalIcons() {
            return conditionalIcons;
        }

        public ActionRouteMap actions() {
            return actions;
        }

        public int updateTicks() {
            return updateTicks;
        }

        public List<Integer> directSlots() {
            return directSlots;
        }

        public MenuCondition visibleCondition() {
            return visibleCondition;
        }
    }
}
