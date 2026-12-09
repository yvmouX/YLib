package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuScheduler;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 按插件隔离的菜单调度注入点测试。
 */
class SchedulerInjectionTest {

    private final Plugin plugin = mock(Plugin.class);

    @BeforeAll
    static void setUp() {
        TestServer.install();
    }

    @AfterEach
    void tearDown() {
        MenuScheduler.reset();
        assertFalse(MenuScheduler.injected(plugin), "用例之间必须复位");
    }

    @Test
    @DisplayName("注入后：任务交给对应插件宿主，不再就地执行")
    void injectedSinkReceivesTask() {
        final List<String> ran = new ArrayList<String>();
        MenuScheduler.register(plugin, task -> ran.add("deferred"));
        assertTrue(MenuScheduler.injected(plugin));

        MenuScheduler.runNextTick(plugin, () -> ran.add("ran"));

        assertEquals(java.util.Collections.singletonList("deferred"), ran,
                "任务应当交给宿主，而不是就地执行");
    }

    @Test
    @DisplayName("宿主没注入：没有服务端时就地执行")
    void fallsBackToInlineWhenNoServer() {
        final List<String> ran = new ArrayList<String>();
        MenuScheduler.runNextTick(null, () -> ran.add("ran"));
        assertEquals(java.util.Collections.singletonList("ran"), ran,
                "拿不到调度器时应当就地跑，而不是把刷新吞掉");
    }

    @Test
    @DisplayName("宿主实现抛异常：回退，不把这次刷新丢掉")
    void brokenSinkFallsBack() {
        MenuScheduler.register(plugin, task -> {
            throw new IllegalStateException("宿主自己的调度器坏了");
        });
        final List<String> ran = new ArrayList<String>();
        MenuScheduler.runNextTick(plugin, () -> ran.add("ran"));
        assertEquals(java.util.Collections.singletonList("ran"), ran);
    }

    @Test
    @DisplayName("null 任务：什么也不做（不抛）")
    void nullTaskIsIgnored() {
        MenuScheduler.register(plugin, task -> {
            throw new AssertionError("不该被调用");
        });
        MenuScheduler.runNextTick(plugin, null);
    }

    @Test
    @DisplayName("注入 null 恢复默认回退")
    void registerNullRestoresFallback() {
        MenuScheduler.register(plugin, task -> {
        });
        assertTrue(MenuScheduler.injected(plugin));
        MenuScheduler.register(plugin, null);
        assertFalse(MenuScheduler.injected(plugin));
    }

    @Test
    @DisplayName("Menus.scheduler(plugin, ...) 转发到按插件隔离的注入点")
    void menusForwardsToSink() {
        final List<String> ran = new ArrayList<String>();
        Menus.scheduler(plugin, task -> ran.add("via-menus"));
        MenuScheduler.runNextTick(plugin, () -> ran.add("ran"));
        assertEquals(java.util.Collections.singletonList("via-menus"), ran);
    }
}
