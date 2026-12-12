package dev.dimlu.core.auth.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** refresh_tokens 表数据对象（P2-SPEC-JWT §3.2）：token_hash = sha256(原文)，原文永不落库。 */
@TableName("refresh_tokens")
public class RefreshTokenDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(value = "user_id", typeHandler = UuidTypeHandler.class)
    private UUID userId;
    @TableField("token_hash")
    private String tokenHash;
    @TableField("expires_at")
    private Instant expiresAt;
    @TableField("rotated_at")
    private Instant rotatedAt;
    @TableField("revoked_at")
    private Instant revokedAt;
    @TableField("created_at")
    private Instant createdAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Instant getRotatedAt() { return rotatedAt; }
    public void setRotatedAt(Instant rotatedAt) { this.rotatedAt = rotatedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public void setRevokedAt(Instant revokedAt) { this.revokedAt = revokedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
