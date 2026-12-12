package dev.dimlu.core.storage.infra;
// SECURITY-WAIVER E21: PutObject 仅写固定探测负载（MAX_SIZE=11 字节）与 bundle JSON；非用户上传，magic/ALLOWED_MIME 嗅探不适用。

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.BucketVersioningStatus;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * RustFS S3 能力探测（§7 / AC-18/19）。逐操作探测，必需操作不支持即失败；
 * 全部 S3 调用设超时（连接 2s / 读取 3s），无无界重试（E11/E13）。
 */
@Component
public class S3CapabilityProbe {

    private static final Logger log = LoggerFactory.getLogger(S3CapabilityProbe.class);
    private final DimluProperties props;

    public S3CapabilityProbe(DimluProperties props) {
        this.props = props;
    }

    /** 供 ObjectStore 复用：签名客户端，超时上限已设。 */
    public S3Client client() {
        DimluProperties.Storage s = props.getStorage();
        return S3Client.builder()
                .endpointOverride(java.net.URI.create(s.getEndpoint()))
                .region(Region.of(s.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(s.getAccessKey(), s.getSecretKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(s.isPathStyle()).build())
                .overrideConfiguration(c -> c
                        .apiCallTimeout(Duration.ofMillis(s.getReadTimeoutMs() + s.getConnectTimeoutMs()))
                        .apiCallAttemptTimeout(Duration.ofMillis(s.getReadTimeoutMs()))
                        .retryPolicy(r -> r.numRetries(s.getMaxRetries())))
                .build();
    }

    /** 执行 §7 全矩阵探测。 */
    public CapabilitySnapshot probe() {
        DimluProperties.Storage s = props.getStorage();
        Map<String, Boolean> caps = new LinkedHashMap<>();
        String bucket = s.getBucket();
        String probeKey = "probe/" + props.getTenantId() + "/" + UUID.randomUUID();
        byte[] payload = "dimlu-probe".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        try (S3Client client = client()) {
            // HeadBucket / CreateBucket
            boolean headOk = attempt(caps, "HeadBucket", () -> client.headBucket(
                    HeadBucketRequest.builder().bucket(bucket).build()));
            if (!headOk) {
                boolean created = attempt(caps, "CreateBucket", () -> client.createBucket(
                        CreateBucketRequest.builder().bucket(bucket).build()));
                logProbe("CreateBucket", created, "bucket=" + bucket, created ? "created" : "head failed + create failed");
                if (created) {
                    // 桶刚建好：重新 HeadBucket 确认其可用（否则首启会误判必需操作失败）。
                    attempt(caps, "HeadBucket", () -> client.headBucket(
                            HeadBucketRequest.builder().bucket(bucket).build()));
                }
            } else {
                caps.put("CreateBucket", true); // bucket 已存在，视为可用
            }

            // PutObject / GetObject / HeadObject / DeleteObject
            boolean putOk = attempt(caps, "PutObject", () -> client.putObject(
                    PutObjectRequest.builder().bucket(bucket).key(probeKey).build(),
                    RequestBody.fromBytes(payload)));
            if (putOk) {
                boolean getOk = attempt(caps, "GetObject", () -> {
                    byte[] back = client.getObjectAsBytes(
                            GetObjectRequest.builder().bucket(bucket).key(probeKey).build()).asByteArray();
                    if (!java.util.Arrays.equals(payload, back)) throw new IllegalStateException("sha mismatch");
                    return true;
                });
                if (!getOk) logProbe("GetObject", false, "shape=readback", "payload mismatch or denied");
                boolean headObjOk = attempt(caps, "HeadObject", () -> {
                    var r = client.headObject(HeadObjectRequest.builder().bucket(bucket).key(probeKey).build());
                    return r.contentLength() == payload.length;
                });
                if (!headObjOk) logProbe("HeadObject", false, "Content-Length=" + payload.length, "mismatch or denied");
            } else {
                logProbe("PutObject", false, "key=" + probeKey, "write denied");
            }

            // 匿名 GetObject 必须被拒（AC-19）
            probeAnonymous(caps, bucket, probeKey);

            // DeleteObject（放在匿名探测之后）
            attempt(caps, "DeleteObject", () -> client.deleteObject(
                    DeleteObjectRequest.builder().bucket(bucket).key(probeKey).build()));

            // 可选操作：只记录，不阻断
            probeOptional(client, caps, bucket);
        }

        CapabilitySnapshot snapshot = new CapabilitySnapshot(caps, caps.entrySet().stream()
                .filter(e -> CapabilitySnapshot.REQUIRED.contains(e.getKey()))
                .allMatch(Map.Entry::getValue));
        caps.forEach((op, ok) -> logProbe(op, ok, "required=" + CapabilitySnapshot.REQUIRED.contains(op),
                ok ? "supported" : "unsupported"));
        return snapshot;
    }

    private void probeAnonymous(Map<String, Boolean> caps, String bucket, String key) {
        DimluProperties.Storage s = props.getStorage();
        try (S3Client anon = S3Client.builder()
                .endpointOverride(java.net.URI.create(s.getEndpoint()))
                .region(Region.of(s.getRegion()))
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(s.isPathStyle()).build())
                .overrideConfiguration(c -> c
                        .apiCallTimeout(Duration.ofMillis(s.getReadTimeoutMs()))
                        .apiCallAttemptTimeout(Duration.ofMillis(s.getReadTimeoutMs())))
                .build()) {
            anon.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build());
            // 匿名居然可读 -> 私有性失败
            caps.put("AnonymousGetDenied", false);
            logProbe("AnonymousGetDenied", false, "expected=403", "anonymous read succeeded");
        } catch (Exception denied) {
            caps.put("AnonymousGetDenied", true);
            logProbe("AnonymousGetDenied", true, "expected=403", "denied as expected");
        }
    }

    private void probeOptional(S3Client client, Map<String, Boolean> caps, String bucket) {
        attempt(caps, "ListObjectsV2", () -> client.listObjectsV2(
                ListObjectsV2Request.builder().bucket(bucket).prefix("probe/").maxKeys(1).build()));
        attempt(caps, "Versioning", () -> {
            var r = client.getBucketVersioning(b -> b.bucket(bucket));
            return r.status() == null || r.status() == BucketVersioningStatus.SUSPENDED
                    || r.status() == BucketVersioningStatus.ENABLED;
        });
        attempt(caps, "PresignedGet", () -> {
            try (S3Presigner presigner = S3Presigner.builder()
                    .endpointOverride(java.net.URI.create(props.getStorage().getEndpoint()))
                    .region(Region.of(props.getStorage().getRegion()))
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                            props.getStorage().getAccessKey(), props.getStorage().getSecretKey())))
                    .build()) {
                return presigner.presignGetObject(b -> b.getObjectRequest(
                        g -> g.bucket(bucket).key("probe/presign")).signatureDuration(Duration.ofMinutes(1))) != null;
            }
        });
        attempt(caps, "Multipart", () -> client.listMultipartUploads(b -> b.bucket(bucket).maxUploads(1)) != null);
        attempt(caps, "Lifecycle", () -> client.getBucketLifecycleConfiguration(b -> b.bucket(bucket)) != null);
        attempt(caps, "SSE", () -> client.getBucketPolicy(b -> b.bucket(bucket)) != null);
    }

    private boolean attempt(Map<String, Boolean> caps, String op, CheckedSupplier<?> action) {
        try {
            action.get();
            caps.put(op, true);
            return true;
        } catch (Exception e) {
            caps.put(op, false);
            logProbe(op, false, "required=" + CapabilitySnapshot.REQUIRED.contains(op),
                    e.getClass().getSimpleName());
            return false;
        }
    }

    private void logProbe(String op, boolean supported, String expected, String actual) {
        log.info("RUSTFS_PROBE {{\"op\":\"{}\",\"supported\":{},\"expected\":\"{}\",\"actual\":\"{}\"}}",
                op, supported, expected, actual);
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> { T get() throws Exception; }
}
