package cn.yvmou.ylib.logger;

import cn.yvmou.ylib.PluginInfo;
import cn.yvmou.ylib.TestServer;
import cn.yvmou.ylib.utils.LegacyCodes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 按插件隔离的日志实现测试。
 */
class LoggerImplTest {

    private static final class Collector extends Handler {
        final List<LogRecord> records = new ArrayList<LogRecord>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        String text() {
            StringBuilder text = new StringBuilder();
            for (LogRecord record : records) {
                text.append(record.getLevel()).append('|').append(record.getMessage()).append('\n');
            }
            return text.toString();
        }
    }

    private static Collector collector;

    @BeforeAll
    static void setUp() {
        TestServer.install();
        collector = new Collector();
        java.util.logging.Logger.getLogger("").addHandler(collector);
    }

    @AfterEach
    void reset() {
        collector.records.clear();
    }

    private static Logger newLogger() {
        return new LoggerImpl(PluginInfo.standalone("MyPlugin"));
    }

    private static String last() {
        assertFalse(collector.records.isEmpty(), "没有写出任何日志");
        return collector.records.get(collector.records.size() - 1).getMessage();
    }

    @Test
    @DisplayName("四条方法映射到标准日志级别")
    void levels() {
        Logger logger = newLogger();
        logger.debug("d");
        logger.info("i");
        logger.warn("w");
        logger.error("e");

        assertEquals(4, collector.records.size(), collector.text());
        assertEquals(Level.INFO, collector.records.get(0).getLevel());
        assertEquals(Level.INFO, collector.records.get(1).getLevel());
        assertEquals(Level.WARNING, collector.records.get(2).getLevel());
        assertEquals(Level.SEVERE, collector.records.get(3).getLevel());
    }

    @Test
    @DisplayName("开了调试就一定要看得见")
    void debugIsActuallyVisible() {
        Logger logger = newLogger();
        logger.debug("一条调试");
        assertEquals(1, collector.records.size());
        assertTrue(last().contains("[DEBUG]"), last());
    }

    @Test
    @DisplayName("四条方法格式一致：插件前缀 + [级别] + 正文")
    void uniformFormat() {
        Logger logger = newLogger();
        logger.info("一条信息");
        assertTrue(last().startsWith("MyPlugin[INFO] "), last());
        assertTrue(last().endsWith("一条信息"), last());

        collector.records.clear();
        logger.warn("一条警告");
        assertTrue(last().startsWith("MyPlugin[WARN] "), last());
    }

    @Test
    @DisplayName("色码在写进日志前被剥掉")
    void stripsColorCodes() {
        Logger logger = newLogger();
        logger.info("&a绿色 &l加粗 &7灰色");
        String written = last();
        assertFalse(written.contains(LegacyCodes.section() + ""), "日志里不该残留段落符：" + written);
        assertFalse(written.contains("&a"), "日志里不该残留 & 码：" + written);
        assertTrue(written.endsWith("绿色 加粗 灰色"), written);
    }

    @Test
    @DisplayName("{} 占位符按顺序替换")
    void placeholders() {
        Logger logger = newLogger();
        logger.info("玩家 {} 在 {} 执行了 {}", "Steve", "world", "buy");
        assertTrue(last().endsWith("玩家 Steve 在 world 执行了 buy"), last());
    }

    @Test
    @DisplayName("参数多于占位符：忽略多余的，不抛")
    void extraArgsIgnored() {
        Logger logger = newLogger();
        logger.info("只有 {} 个占位符", "一", "二", "三");
        assertTrue(last().endsWith("只有 一 个占位符"), last());
    }

    @Test
    @DisplayName("占位符多于参数：剩下的原样保留")
    void missingArgsKeepPlaceholder() {
        Logger logger = newLogger();
        logger.info("{} 和 {}", "一");
        assertTrue(last().endsWith("一 和 {}"), last());
    }

    @Test
    @DisplayName("没有占位符也传参数：正文不受影响")
    void noPlaceholder() {
        Logger logger = newLogger();
        logger.info("没有占位符", "多余的");
        assertTrue(last().endsWith("没有占位符"), last());
    }

    @Test
    @DisplayName("debug 开关按插件实例完全隔离")
    void debugIsolatedPerPlugin() {
        Logger loggerA = new LoggerImpl("PluginA");
        Logger loggerB = new LoggerImpl("PluginB");

        loggerA.setDebug(false);
        assertFalse(loggerA.isDebug());
        assertTrue(loggerB.isDebug());

        loggerA.debug("来自A不该出现");
        loggerB.debug("来自B应该出现");

        assertEquals(1, collector.records.size(), collector.text());
        assertTrue(last().startsWith("PluginB[DEBUG] "), last());
    }

    @Test
    @DisplayName("debug 只影响 debug，不影响其它级别")
    void debugSwitchDoesNotAffectOthers() {
        Logger logger = newLogger();
        logger.setDebug(false);
        logger.debug("d");
        logger.info("i");
        logger.warn("w");
        assertEquals(2, collector.records.size(), collector.text());
    }

    @Test
    @DisplayName("error(Throwable, ...) 写出两条：一条正文 + 一条带堆栈的异常")
    void throwableGetsOwnRecord() {
        Logger logger = newLogger();
        IllegalStateException failure = new IllegalStateException("坏了");
        logger.error(failure, "执行失败: {}", "任务A");

        assertEquals(2, collector.records.size(), collector.text());
        assertTrue(collector.records.get(0).getMessage().endsWith("执行失败: 任务A"),
                collector.records.get(0).getMessage());
        assertNotNull(collector.records.get(1).getThrown());
        assertEquals(failure, collector.records.get(1).getThrown());
    }

    @Test
    @DisplayName("error(Throwable=null, ...) 只写正文，不写空堆栈")
    void nullThrowableWritesOneRecord() {
        Logger logger = newLogger();
        logger.error((Throwable) null, "只是错误");
        assertEquals(1, collector.records.size(), collector.text());
        assertTrue(last().endsWith("只是错误"), last());
    }

    @Test
    @DisplayName("不带异常的 error(...) 只写一条")
    void plainErrorWritesOneRecord() {
        Logger logger = newLogger();
        logger.error("出错了: {}", "原因");
        assertEquals(1, collector.records.size(), collector.text());
    }
}
