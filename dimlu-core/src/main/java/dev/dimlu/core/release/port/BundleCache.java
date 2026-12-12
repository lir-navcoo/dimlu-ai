package dev.dimlu.core.release.port;

import java.util.Optional;

/**
 * bundle 读取加速缓存端口（#107a）。
 *
 * <p>契约：缓存只是 RustFS 之前的加速层，不是事实源。{@code get} 的任何失败
 * （连接失败、超时、坏字节）都必须返回 {@link Optional#empty()}，由调用方回源；
 * {@code put} / {@code delete} 失败不得向上抛异常。
 */
public interface BundleCache {

    /** 读缓存。失败一律返回 empty，不得抛异常、不得返回未校验字节以外的语义。 */
    Optional<byte[]> get(String key);

    /** 写入已通过签名/schemaHash/内容寻址校验的字节。写失败只记事件，不影响请求。 */
    void put(String key, byte[] value);

    /** 删除单个坏值 key（精确删除，禁止批量/通配）。 */
    void delete(String key);
}
