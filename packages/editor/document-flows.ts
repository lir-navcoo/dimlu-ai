import { FLOWS_EXTENSION_KEY } from '../flow-model/flow-types';
import type { DocumentHost } from './document-context';
import type { ApplicationSchema, Json } from '../schema/types';

/**
 * 流程声明（extensions["dimlu:flows"]）的草稿写入（P4-SPEC-ORCHESTRATION §3.5）。
 * 编辑器产物只有 JSON 声明；BPMN/翻译一律在服务端 TS 编译链，前端零翻译纪律（AC-OR-21）。
 */
export class DocumentFlows {
  constructor(private readonly host: DocumentHost) {}

  setFlowsDeclaration = (payload: unknown, change = '修改流程编排声明'): boolean => {
    const schema = structuredClone(this.host.plan().schema) as ApplicationSchema;
    if (typeof payload !== 'object' || payload === null || Array.isArray(payload))
      throw new Error('流程声明必须是对象（flow-model.v0.1.json 载荷）');
    const extensions: Record<string, Json> = { ...(schema.extensions ?? {}) };
    extensions[FLOWS_EXTENSION_KEY] = structuredClone(payload) as Json;
    schema.extensions = extensions;
    return this.host.commit(schema, change);
  };

  removeFlowsDeclaration = (change = '移除流程编排声明'): boolean => {
    const schema = structuredClone(this.host.plan().schema) as ApplicationSchema;
    if (!schema.extensions || !(FLOWS_EXTENSION_KEY in schema.extensions)) return false;
    const extensions = { ...schema.extensions };
    delete extensions[FLOWS_EXTENSION_KEY];
    schema.extensions = extensions;
    return this.host.commit(schema, change);
  };
}
