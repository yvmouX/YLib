package cn.yvmou.ylib.dialog;

import cn.yvmou.ylib.dialog.spi.DialogBackend;
import cn.yvmou.ylib.logger.Logger;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.ServiceLoader;

/**
 * 重定位安全的 {@link DialogBackend} 探测与加载器（严格 Java 8）。
 * <p>
 * 必须严格按顺序执行两道前置守卫，避免在 Java 8/17、Spigot 或 1.19.4–1.21.5 服务端上触发
 * {@link UnsupportedClassVersionError} 或 {@link NoClassDefFoundError}：
 * </p>
 * <ol>
 *     <li>通过 {@code Class.forName("io.papermc.paper.dialog.Dialog", false, cl)} 仅探查类存在性（绝不初始化）；</li>
 *     <li>检查当前 JVM 主版本 {@code >= 21}（反射探测 {@code Runtime.version()} 并回退系统属性，兼容 Java 8 运行时）；</li>
 *     <li>先尝试 {@link ServiceLoader} 发现后端，再以接口同包名拼接 {@code PaperDialogBackend} 兜底（Shadow 重定位安全）。</li>
 * </ol>
 */
final class DialogBackendLoader {

    static final String PAPER_DIALOG_CLASS = "io.papermc.paper.dialog.Dialog";
    static final String DEFAULT_BACKEND_SIMPLE_NAME = "PaperDialogBackend";
    static final int MIN_JVM_FEATURE_VERSION = 21;

    private DialogBackendLoader() {
    }

    @Nullable
    static DialogBackend discover(@Nullable Logger logger) {
        ClassLoader cl = DialogBackend.class.getClassLoader();
        if (!isPaperDialogApiPresent(cl)) {
            return null;
        }
        if (detectJvmFeatureVersion() < MIN_JVM_FEATURE_VERSION) {
            return null;
        }

        Throwable failure = null;

        // 1) 标准 ServiceLoader 查找（使用加载接口的插件类加载器，避免依赖 TCCL）
        try {
            ServiceLoader<DialogBackend> loader = ServiceLoader.load(DialogBackend.class, cl);
            Iterator<DialogBackend> it = loader.iterator();
            while (true) {
                boolean hasNext;
                try {
                    hasNext = it.hasNext();
                } catch (Throwable ex) {
                    if (failure == null) {
                        failure = ex;
                    }
                    break;
                }
                if (!hasNext) {
                    break;
                }
                try {
                    DialogBackend candidate = it.next();
                    if (candidate != null && candidate.isAvailable()) {
                        return candidate;
                    }
                } catch (Throwable ex) {
                    if (failure == null) {
                        failure = ex;
                    }
                }
            }
        } catch (Throwable ex) {
            if (failure == null) {
                failure = ex;
            }
        }

        // 2) 重定位安全回退：接口所在包 + PaperDialogBackend
        Package spiPkg = DialogBackend.class.getPackage();
        if (spiPkg != null) {
            try {
                Class<?> implClass = Class.forName(
                        spiPkg.getName() + "." + DEFAULT_BACKEND_SIMPLE_NAME,
                        true,
                        cl
                );
                DialogBackend candidate = DialogBackend.class.cast(implClass.getDeclaredConstructor().newInstance());
                if (candidate.isAvailable()) {
                    return candidate;
                }
            } catch (Throwable ex) {
                if (failure == null) {
                    failure = ex;
                }
            }
        }

        if (failure != null && logger != null) {
            logger.warn("Native Dialog backend failed to initialize (falling back safely): " + failure.getMessage());
        }
        return null;
    }

    static boolean isPaperDialogApiPresent(@Nullable ClassLoader classLoader) {
        try {
            Class.forName(PAPER_DIALOG_CLASS, false, classLoader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 检测当前 JVM 主版本号（Java 8 返回 8，Java 17 返回 17，Java 21 返回 21）。
     * 通过反射探测 Java 9+ {@code Runtime.version().feature()}，并回退系统属性，确保在 Java 8 字节码下零链接错误。
     */
    static int detectJvmFeatureVersion() {
        try {
            Method versionMethod = Runtime.class.getMethod("version");
            Object version = versionMethod.invoke(null);
            if (version != null) {
                Method featureMethod = version.getClass().getMethod("feature");
                Object feature = featureMethod.invoke(version);
                if (feature instanceof Integer) {
                    return ((Integer) feature).intValue();
                }
            }
        } catch (Throwable ignored) {
        }
        int parsed = parseFeatureVersion(System.getProperty("java.specification.version"));
        if (parsed > 0) {
            return parsed;
        }
        return parseFeatureVersion(System.getProperty("java.version"));
    }

    static int parseFeatureVersion(@Nullable String raw) {
        if (raw == null) {
            return -1;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return -1;
        }
        if (s.startsWith("1.")) {
            s = s.substring(2);
        }
        int end = 0;
        while (end < s.length() && Character.isDigit(s.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return -1;
        }
        try {
            return Integer.parseInt(s.substring(0, end));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }
}
