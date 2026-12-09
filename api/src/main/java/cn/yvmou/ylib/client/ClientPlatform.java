package cn.yvmou.ylib.client;

/**
 * 玩家客户端运行平台类型（适配网易双端互通 PC Java / PE 基岩架构）。
 */
public enum ClientPlatform {

    PC_JAVA,
    PE_BEDROCK,
    UNKNOWN;

    public boolean isBedrock() {
        return this == PE_BEDROCK;
    }

    public boolean isJava() {
        return this == PC_JAVA;
    }
}
