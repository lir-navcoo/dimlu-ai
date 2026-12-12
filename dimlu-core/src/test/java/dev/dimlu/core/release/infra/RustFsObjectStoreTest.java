package dev.dimlu.core.release.infra;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * #108 A1：bundle 回源时 SDK 连接失败/服务端 5xx 映射为 503/STORAGE_UNSUPPORTED，
 * 且 4xx（对象缺失）不被吞噬成 503，守住 404/422 的既有语义边界。
 */
class RustFsObjectStoreTest {

    private S3Client client;
    private RustFsObjectStore store;

    @BeforeEach
    void setUp() {
        client = mock(S3Client.class);
        S3CapabilityProbe probe = mock(S3CapabilityProbe.class);
        when(probe.client()).thenReturn(client);
        DimluProperties props = new DimluProperties();
        props.setTenantId(UUID.randomUUID());
        props.getStorage().setBucket("dimlu-test");
        store = new RustFsObjectStore(probe, props);
    }

    private void getThrows(RuntimeException failure) {
        when(client.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(failure);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sdkClientFailureMapsToStorageUnsupported503() {
        getThrows(SdkClientException.create("connection refused"));

        BusinessException ex = assertThrows(BusinessException.class, () -> store.get("bundles/t/k.json"));
        assertEquals(ErrorCode.STORAGE_UNSUPPORTED, ex.error());
        assertEquals(503, ex.httpStatus());
        assertEquals("required storage operation unavailable", ex.getMessage());
        assertEquals(List.of("GetObject"), ((Map<?, ?>) ex.data()).get("unsupportedOperations"));
    }

    @Test
    void s3Server5xxMapsToStorageUnsupported503() {
        getThrows(S3Exception.builder().statusCode(503).message("slow down").build());

        BusinessException ex = assertThrows(BusinessException.class, () -> store.get("bundles/t/k.json"));
        assertEquals(ErrorCode.STORAGE_UNSUPPORTED, ex.error());
        assertEquals(503, ex.httpStatus());
    }

    @Test
    void noSuchKeyIsNotSwallowedInto503() {
        getThrows(NoSuchKeyException.builder().statusCode(404).message("missing").build());

        Exception ex = assertThrows(Exception.class, () -> store.get("bundles/t/k.json"));
        assertFalse(ex instanceof BusinessException,
                "NoSuchKey 是对象缺失（4xx），不是'存储不可用'，不得映射 503");
    }

    @Test
    void successfulGetStillReturnsBytes() {
        byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
        ResponseBytes<GetObjectResponse> body = ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), payload);
        when(client.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(body);

        assertArrayEquals(payload, store.get("bundles/t/k.json"));
    }
}
