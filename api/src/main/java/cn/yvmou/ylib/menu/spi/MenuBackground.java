package cn.yvmou.ylib.menu.spi;

import java.util.Objects;

/**
 * 菜单位图底板规格（不可变值对象），交给 {@link MenuTitleDecorator} 渲染至容器标题。
 */
public final class MenuBackground {

    private final String image;
    private final int shift;
    private final int backShift;
    private final String bedrockFallback;

    public MenuBackground(String image, int shift, int backShift) {
        this(image, shift, backShift, null);
    }

    public MenuBackground(String image, int shift, int backShift, String bedrockFallback) {
        this.image = image;
        this.shift = shift;
        this.backShift = backShift;
        this.bedrockFallback = bedrockFallback;
    }

    /** 底板图片标识（例如 {@code pt:gui/main_hub}）。 */
    public String image() {
        return image;
    }

    /** 底板起始水平像素偏移（例如 {@code -8}）。 */
    public int shift() {
        return shift;
    }

    /** 底板后将光标拉回文字起点的像素偏移（例如 {@code -176}）。 */
    public int backShift() {
        return backShift;
    }

    /** 基岩版客户端可选回退标题；{@code null} 表示沿用菜单级 {@code bedrock-title} 或普通标题。 */
    public String bedrockFallback() {
        return bedrockFallback;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof MenuBackground)) {
            return false;
        }
        MenuBackground that = (MenuBackground) other;
        return shift == that.shift
                && backShift == that.backShift
                && Objects.equals(image, that.image)
                && Objects.equals(bedrockFallback, that.bedrockFallback);
    }

    @Override
    public int hashCode() {
        return Objects.hash(image, Integer.valueOf(shift), Integer.valueOf(backShift), bedrockFallback);
    }

    @Override
    public String toString() {
        return "MenuBackground{image='" + image + "', shift=" + shift
                + ", backShift=" + backShift + ", bedrockFallback='" + bedrockFallback + "'}";
    }
}
