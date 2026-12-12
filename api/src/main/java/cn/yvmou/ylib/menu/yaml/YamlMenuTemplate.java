package cn.yvmou.ylib.menu.yaml;

import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuBuilder;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuContainerType;
import cn.yvmou.ylib.menu.MenuEventSpec;
import cn.yvmou.ylib.menu.MenuIconState;
import cn.yvmou.ylib.menu.MenuTemplate;
import cn.yvmou.ylib.menu.SymbolBinder;
import cn.yvmou.ylib.menu.spi.MenuBackground;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 纯 YAML 菜单模板：将 {@link YamlMenuSpec} 无缝接入统一 {@link MenuBuilder} / {@link cn.yvmou.ylib.menu.MenuDefinition} /
 * {@link cn.yvmou.ylib.menu.MenuView} 引擎，并记住来源文件以支持 {@code Menus.reload} / {@code Menus.reloadAll} 热重载。
 */
public final class YamlMenuTemplate implements MenuTemplate {

    private final Plugin plugin;
    private final File sourceFile;
    private final String defaultId;
    private volatile YamlMenuSpec spec;

    public YamlMenuTemplate(Plugin plugin, YamlMenuSpec spec) {
        this(plugin, spec, null, spec == null ? null : spec.id());
    }

    public YamlMenuTemplate(Plugin plugin, YamlMenuSpec spec, File sourceFile) {
        this(plugin, spec, sourceFile, spec == null ? null : spec.id());
    }

    public YamlMenuTemplate(Plugin plugin, YamlMenuSpec spec, File sourceFile, String defaultId) {
        if (spec == null) {
            throw new MenuConfigException("YamlMenuSpec 不能为 null");
        }
        this.plugin = plugin;
        this.spec = spec;
        this.sourceFile = sourceFile;
        this.defaultId = defaultId != null ? defaultId : spec.id();
    }

    /** 当前生效的 YAML 菜单规格。 */
    public YamlMenuSpec spec() {
        return spec;
    }

    /** 来源文件（由内存 {@link YamlConfiguration} 加载时为 {@code null}）。 */
    public File sourceFile() {
        return sourceFile;
    }

    /**
     * 若本模板来自磁盘文件，则重新从磁盘按 UTF-8 解析更新内部 {@link YamlMenuSpec}。
     * 解析失败时抛出 {@link MenuConfigException} 且保持旧规格不受破坏。
     */
    public void reloadFromSource() {
        if (sourceFile == null) {
            return;
        }
        if (!sourceFile.isFile()) {
            throw new MenuConfigException("YAML 菜单文件不存在: " + sourceFile.getPath());
        }
        YamlConfiguration yaml = YamlMenuLoader.loadUtf8Yaml(sourceFile);
        this.spec = YamlMenuLoader.parse(plugin, defaultId, yaml);
    }

    @Override
    public String menuId() {
        return spec.id();
    }

    @Override
    public MenuContainerType containerType() {
        return spec.containerType();
    }

    @Override
    public int columns() {
        return spec.containerType().columns();
    }

    @Override
    public String[] layout() {
        List<String[]> pages = spec.layouts();
        return pages.isEmpty() ? new String[0] : pages.get(0);
    }

    @Override
    public List<String[]> layouts() {
        return spec.layouts();
    }

    @Override
    public String title() {
        return spec.title();
    }

    @Override
    public List<String> titleFrames() {
        return spec.titleFrames();
    }

    @Override
    public String bedrockTitle() {
        return spec.bedrockTitle();
    }

    @Override
    public MenuBackground background() {
        return spec.background();
    }

    @Override
    public int titleUpdateTicks() {
        return spec.titleUpdateTicks();
    }

    @Override
    public int defaultUpdateTicks() {
        return spec.defaultUpdateTicks();
    }

    @Override
    public MenuEventSpec events() {
        return spec.events();
    }

    @Override
    public Map<String, String> defaultArgs() {
        return spec.defaultArgs();
    }

    @Override
    public long sessionTtl() {
        return spec.sessionTtl();
    }

    @Override
    public void declare(MenuBuilder b) {
        YamlMenuSpec current = this.spec;
        b.allowUndefinedDotAsEmpty(true);
        b.containerType(current.containerType());
        b.interaction(current.interaction());
        b.delayedRefresh(current.delayedRefresh());
        b.background(current.background());
        b.titleFrames(current.titleFrames());
        b.bedrockTitle(current.bedrockTitle());
        b.titleUpdate(current.titleUpdateTicks());
        b.update(current.defaultUpdateTicks());
        b.events(current.events());
        b.defaultArgs(current.defaultArgs());
        b.sessionTtl(current.sessionTtl());
        if (current.filler() != null) {
            b.overrideFiller(current.filler());
        }

        for (YamlMenuSpec.SymbolSpec sym : current.symbolSpecs().values()) {
            SymbolBinder binder = b.symbol(sym.symbol(), sym.configKey());
            if (!sym.frames().isEmpty()) {
                binder.frames(sym.frames());
            } else if (sym.items() != null) {
                binder.of(Items.basedOn(sym.items()));
            }
            for (MenuIconState icon : sym.conditionalIcons()) {
                binder.icon(icon);
            }
            if (sym.updateTicks() > 0) {
                binder.update(sym.updateTicks());
            }
            if (!sym.actions().isEmpty()) {
                binder.actions(sym.actions());
            }
            if (!sym.directSlots().isEmpty()) {
                binder.slots(sym.directSlots());
            }
            if (sym.visibleCondition() != null) {
                binder.visibleWhen(sym.visibleCondition());
            }
        }
    }
}
