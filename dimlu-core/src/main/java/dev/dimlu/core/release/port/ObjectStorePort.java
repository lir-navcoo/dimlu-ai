package dev.dimlu.core.release.port;

/** 对象存储端口（§6.3）：P1 指向 RustFS，通过 S3 兼容 API，不绑私有接口。 */
public interface ObjectStorePort {

    /** 写入内容寻址对象（幂等：同 key 同字节），返回对象大小（HeadObject）。 */
    long put(String key, byte[] content);

    /** 读取对象字节。 */
    byte[] get(String key);

    /** HeadObject 存在性检查。 */
    boolean exists(String key);
}
