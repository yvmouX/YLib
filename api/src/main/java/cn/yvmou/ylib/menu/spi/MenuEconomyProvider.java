package cn.yvmou.ylib.menu.spi;

import org.bukkit.entity.Player;

import java.math.BigDecimal;

/**
 * 经济系统 SPI（宿主用于桥接 Vault / PlayerPoints / 自定义多币种经济插件）。
 */
public interface MenuEconomyProvider {

    /**
     * 查询玩家在指定币种下的余额。
     *
     * @param player   玩家
     * @param currency 币种标识；{@code null} 或空白表示默认主货币
     * @return 当前余额
     */
    double balance(Player player, String currency);

    /**
     * 从玩家账户扣除指定金额。
     *
     * @param player   玩家
     * @param currency 币种标识；{@code null} 或空白表示默认主货币
     * @param amount   扣除金额
     * @return 是否扣款成功
     */
    boolean withdraw(Player player, String currency, double amount);

    /**
     * 向玩家账户存入指定金额。
     *
     * @param player   玩家
     * @param currency 币种标识；{@code null} 或空白表示默认主货币
     * @param amount   存入金额
     * @return 是否入账成功
     */
    boolean deposit(Player player, String currency, double amount);

    /**
     * 格式化金额文本（默认去除尾部多余小数零）。
     */
    default String format(String currency, double amount) {
        String number;
        if (Double.isNaN(amount) || Double.isInfinite(amount)) {
            number = String.valueOf(amount);
        } else if (amount == 0.0D) {
            number = "0";
        } else {
            number = BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString();
        }
        if (currency == null || currency.trim().isEmpty()) {
            return number;
        }
        return number + " " + currency.trim();
    }
}
