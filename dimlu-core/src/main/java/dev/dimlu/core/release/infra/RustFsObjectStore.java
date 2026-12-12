package dev.dimlu.core.release.infra;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.release.port.ObjectStorePort;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** RustFS 对象存储实现（§6.3）：签名 S3 客户端，超时来自配置。 */
@Component
public class RustFsObjectStore implements ObjectStorePort {

    private static final Logger log = LoggerFactory.getLogger(RustFsObjectStore.class);

    private final S3Client client;
    private final String bucket;

    public RustFsObjectStore(S3CapabilityProbe probeFactory, DimluProperties props) {
        this.client = probeFactory.client();
        this.bucket = props.getStorage().getBucket();
    }

    @Override
    public long put(String key, byte[] content) {
        client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).build(),
                RequestBody.fromBytes(content));
        return client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build()).contentLength();
    }

    /**
     * 回源读取（#108 A1）：SDK 连接失败/超时与服务端 5xx 表示"对象存储不可用"，
     * 转 503/STORAGE_UNSUPPORTED（带 unsupportedOperations），不再被兜底成 500。
     *
     * <p>语义边界：release 不存在由 ReleaseService.get() 抛 404；签名/schemaHash 校验
     * 由 decodeAndVerify 抛 422；对象缺失（NoSuchKey）/拒绝访问等 4xx 不是"不可用"，
     * 原样上抛，不吞噬成 503。
     */
    @Override
    public byte[] get(String key) {
        try {
            return client.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build())
                    .asByteArray();
        } catch (SdkException e) {
            if (!isUnavailable(e)) {
                throw e;
            }
            log.warn("rustfs_storage_unavailable op=GetObject cause={}", e.getClass().getSimpleName());
            throw BusinessException.storageUnsupported(List.of("GetObject"));
        }
    }

    /** 只有客户端侧错误与服务端 5xx 算"存储不可用"；4xx（对象缺失/越权等）不算。 */
    private static boolean isUnavailable(SdkException e) {
        return e instanceof SdkClientException
                || (e instanceof SdkServiceException se && se.statusCode() >= 500);
    }

    @Override
    public boolean exists(String key) {
        try {
            client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }
}
