package org.dromara.common.encrypt.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * api解密属性配置类
 *
 * @author wdhcr
 */
@Data
@ConfigurationProperties(prefix = "api-decrypt")
public class ApiDecryptProperties {

    /**
     * 加密开关
     */
    private Boolean enabled;

    /**
     * 头部标识
     */
    private String headerFlag = "encrypt-key";

    /**
     * 服务端 X25519 公钥（32 字节原始值的 Base64）。可不填；填了会校验和私钥是否一对。
     */
    private String publicKey;

    /**
     * 服务端 X25519 私钥（32 字节原始值的 Base64）。
     */
    private String privateKey;

}
