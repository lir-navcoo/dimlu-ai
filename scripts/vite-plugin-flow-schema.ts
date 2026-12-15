import { copyFileSync, mkdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { Plugin } from 'vite';

/**
 * flow-model schema 构建期同步（P4-SPEC-ORCHESTRATION §3.5 / AC-OR-19）：
 * 唯一签发文件在 dimlu-core 资源侧；前端 AJV 只消费这里的构建期生成副本，
 * 禁止手工编辑副本（禁复制内容 = 副本仅由本插件生成，签发文件变更自动跟随）。
 */
const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const SOURCE = path.join(repoRoot, 'dimlu-core/src/main/resources/schema/flow-model.v0.1.json');
const TARGET_DIR = path.join(repoRoot, 'src/flow-editor/__generated__');
const TARGET = path.join(TARGET_DIR, 'flow-model.v0.1.json');

export function flowSchemaSync(): Plugin {
  return {
    name: 'dimlu-flow-schema-sync',
    buildStart() {
      let source: string;
      try {
        copyFileSync(SOURCE, (mkdirSync(TARGET_DIR, { recursive: true }), TARGET));
        source = SOURCE;
      } catch (reason) {
        throw new Error(
          `flow-model schema 构建期同步失败：无法读取唯一签发文件 ${SOURCE}。` +
            `该文件由架构师签发（P4-SPEC-ORCHESTRATION §3.2），前端不复制、不代签。` +
            `原始错误：${reason instanceof Error ? reason.message : String(reason)}`,
        );
      }
      this.info(`flow-model schema 已从 ${source} 同步到 ${TARGET}`);
    },
  };
}
