package dev.dimlu.core.apikey.infra;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/** api_write_audit 行操作（P4-SPEC §3.3）：只增不改不删——仅继承 insert，无 UPDATE/DELETE 语句（AC-OA-13）。 */
public interface WriteAuditMapper extends BaseMapper<WriteAuditDo> {
}
