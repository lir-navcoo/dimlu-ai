import { afterEach, beforeAll, describe, expect, it } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import FlowEditorDialog from '../src/flow-editor/FlowEditorDialog';
import { registry } from '../src/materials';
import { EditorDocument } from '../packages/editor/document';
import { readFlowsPayload, FLOWS_SCHEMA_VERSION } from '../packages/flow-model/flow-types';
import type { ApplicationSchema } from '../packages/schema/types';
import { TipProvider } from '../src/ui/primitives';

/**
 * AC-OR-19/20 编辑器走查（任务 E2E）：
 * 建流程 → 图上加节点 → 改属性 → JSON 视图同步 → 非法 JSON 图视图拒开并展示 issues → 保存 draft。
 */

afterEach(cleanup);

beforeAll(() => {
  // @xyflow/react 在 jsdom 下的最小渲染前提：可测量尺寸 + 立即回调的 ResizeObserver。
  Object.defineProperty(HTMLElement.prototype, 'offsetWidth', {
    configurable: true,
    get(this: HTMLElement) {
      return this.classList.contains('flow-node') ? 224 : 900;
    },
  });
  Object.defineProperty(HTMLElement.prototype, 'offsetHeight', {
    configurable: true,
    get(this: HTMLElement) {
      return this.classList.contains('flow-node') ? 56 : 600;
    },
  });
  class ResizeObserverStub {
    private callback: ResizeObserverCallback;
    constructor(callback: ResizeObserverCallback) {
      this.callback = callback;
    }
    observe(target: Element) {
      void Promise.resolve().then(() =>
        this.callback(
          [
            {
              target,
              contentRect: {
                width: target.classList.contains('flow-node') ? 224 : 900,
                height: target.classList.contains('flow-node') ? 56 : 600,
              },
            } as unknown as ResizeObserverEntry,
          ],
          this as unknown as ResizeObserver,
        ),
      );
    }
    unobserve() {}
    disconnect() {}
  }
  globalThis.ResizeObserver ??= ResizeObserverStub as unknown as typeof ResizeObserver;
  globalThis.DOMMatrixReadOnly ??= class {
    m22 = 1;
    is2D = true;
    constructor() {}
  } as unknown as typeof DOMMatrixReadOnly;
  (HTMLElement.prototype as unknown as { scrollIntoView?: () => void }).scrollIntoView ??= () => {};
});

function application(): ApplicationSchema {
  return {
    schemaVersion: '0.1.0',
    id: 'flow-e2e',
    title: '流程验收',
    entryPageId: 'page',
    dependencies: {
      components: Object.fromEntries(
        Object.entries(registry.components).map(([id, entry]) => [id, entry.version]),
      ),
      actions: Object.fromEntries(
        Object.entries(registry.actions).map(([id, entry]) => [id, entry.version]),
      ),
    },
    pages: [{ id: 'page', title: '页', state: [], children: [] }],
    extensions: {
      // 供权威语义校验的引用上下文（flow.transport.missing / flow.model.missing 判据）。
      'dimlu:connections': {
        schemaVersion: '0.1.0',
        connections: [],
        queries: { ordersQuery: { kind: 'model', modelId: 'orders', fields: ['id'] } },
      },
      'dimlu:dataModels': {
        schemaVersion: '0.1.0',
        models: [
          {
            id: 'orders',
            title: '订单',
            primary: 'id',
            fields: [{ id: 'id', type: 'string' }],
          },
        ],
      },
    },
  };
}

function openDialog(document?: EditorDocument) {
  const editor = document ?? new EditorDocument(application(), registry);
  const onClose = () => {};
  render(
    <TipProvider>
      <FlowEditorDialog document={editor} onClose={onClose} />
    </TipProvider>,
  );
  return editor;
}

async function createFlow() {
  fireEvent.click(screen.getByRole('button', { name: '新建流程' }));
  await screen.findByText('新建流程 1');
}

describe('流程图编辑器双面同步（AC-OR-20）', () => {
  it('建流程 → 图上加节点 → 改属性 → JSON 视图同步 → 保存 draft', async () => {
    const editor = await openDialogSafe();
    await createFlow();

    // 图上加节点：触发器节点可见，添加步骤后主链出现查询节点
    expect(screen.getByRole('button', { name: /手动触发/ })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '添加步骤' }));
    const stepNode = await screen.findByRole('button', { name: /^查询 / });
    fireEvent.click(stepNode);

    // 改属性：面板内填写 transportId
    const transport = screen.getByLabelText('连接 transportId') as HTMLInputElement;
    fireEvent.change(transport, { target: { value: 'ordersQuery' } });

    // JSON 视图同步：切到源码视图，声明应包含刚才的编辑
    fireEvent.click(screen.getByRole('tab', { name: 'JSON 源码' }));
    await waitFor(() => expect(screen.getByLabelText('流程声明 JSON')).toBeTruthy());
    const source = screen.getByLabelText('流程声明 JSON') as HTMLTextAreaElement;
    const json = JSON.parse(source.value);
    expect(json.schemaVersion).toBe(FLOWS_SCHEMA_VERSION);
    expect(json.flows[0].steps[0]).toMatchObject({ id: 's1', type: 'query', transportId: 'ordersQuery' });
    expect(editor.getSnapshot().plan.schema.extensions?.['dimlu:flows']).toBeUndefined();

    // 保存 draft：图上编辑 → 声明写入 EditorDocument
    fireEvent.click(screen.getByRole('button', { name: '保存到草稿' }));
    const payload = readFlowsPayload(editor.getSnapshot().plan.schema);
    expect(payload?.flows[0].steps[0]).toMatchObject({ type: 'query', transportId: 'ordersQuery' });
  });

  it('非法 JSON：图视图拒绝打开并展示 issues，不静默重排（AC-OR-20）', async () => {
    const editor = new EditorDocument(application(), registry);
    editor.setFlowsDeclaration({
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [{ id: 'f1', title: '流程', trigger: { type: 'manual' }, steps: [] }],
    }, '预置声明');
    openDialog(editor);
    fireEvent.click(screen.getByRole('tab', { name: 'JSON 源码' }));
    const source = await screen.findByLabelText('流程声明 JSON') as HTMLTextAreaElement;
    // 制造结构非法：步骤 type 白名单外
    fireEvent.change(source, {
      target: {
        value: JSON.stringify({
          schemaVersion: FLOWS_SCHEMA_VERSION,
          flows: [
            { id: 'f1', title: '流程', trigger: { type: 'manual' }, steps: [{ id: 's1', type: 'purgeRows' }] },
          ],
        }),
      },
    });
    // 试图切回图视图 → 拒绝 + issues 展示
    fireEvent.click(screen.getByRole('tab', { name: '图视图' }));
    expect(await screen.findByRole('alert')).toBeTruthy();
    expect(screen.getByText(/图视图拒绝打开/)).toBeTruthy();
    expect(screen.getAllByText(/purgeRows|oneOf|结构不合法|flow\.schema\.invalid/).length).toBeGreaterThan(0);
    // 仍停留在源码视图
    expect(screen.getByLabelText('流程声明 JSON')).toBeTruthy();
  });

  it('源码视图合法编辑被图视图全量接收（等价读写）', async () => {
    openDialog();
    await createFlow();
    fireEvent.click(screen.getByRole('tab', { name: 'JSON 源码' }));
    const source = await screen.findByLabelText('流程声明 JSON') as HTMLTextAreaElement;
    const next = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: '改好的流程',
          trigger: { type: 'manual' },
          steps: [{ id: 's1', type: 'query', transportId: 'ordersQuery', input: {} }],
        },
      ],
    };
    fireEvent.change(source, { target: { value: JSON.stringify(next) } });
    fireEvent.click(screen.getByRole('tab', { name: '图视图' }));
    await waitFor(() => expect(screen.getByRole('button', { name: /查询 ordersQuery/ })).toBeTruthy());
  });


  it('源码视图合法编辑可直接保存，不静默丢弃（F-01 / GLOBAL-REVIEW P1）', async () => {
    const editor = await openDialogSafe();
    await createFlow();
    fireEvent.click(screen.getByRole('tab', { name: 'JSON 源码' }));
    const source = await screen.findByLabelText('流程声明 JSON') as HTMLTextAreaElement;
    const next = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: '源码直接保存',
          trigger: { type: 'manual' },
          steps: [{ id: 's1', type: 'query', transportId: 'ordersQuery', input: {} }],
        },
      ],
    };
    fireEvent.change(source, { target: { value: JSON.stringify(next) } });
    // 源码合法编辑必须同步进 payload：保存按钮点亮
    const saveBtn = screen.getByRole('button', { name: '保存到草稿' }) as HTMLButtonElement;
    await waitFor(() => expect(saveBtn.disabled).toBe(false));
    fireEvent.click(saveBtn);
    // 保存后 EditorDocument 中的声明必须是源码编辑内容，而非旧 payload
    const payload = readFlowsPayload(editor.getSnapshot().plan.schema);
    expect(payload?.flows[0].title).toBe('源码直接保存');
    expect(payload?.flows[0].steps[0]).toMatchObject({ type: 'query', transportId: 'ordersQuery' });
  });

  it('校验 issue 就地标注：未声明的 transport 触发节点徽标与计数', async () => {
    const editor = new EditorDocument(application(), registry);
    // 预置连接声明与一条使用未知连接的流程
    editor.setFlowsDeclaration({
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: '流程',
          trigger: { type: 'manual' },
          steps: [{ id: 's1', type: 'query', transportId: 'notDeclared', input: {} }],
        },
      ],
    }, '预置声明');
    openDialog(editor);
    const node = await screen.findByRole('button', { name: /查询 notDeclared，1 个校验问题/ });
    expect(screen.getByText('1 个校验问题')).toBeTruthy();
    // 选中节点 → 属性面板就地展示 issue 明细
    fireEvent.click(node);
    expect(await screen.findByText(/flow\.transport\.missing/)).toBeTruthy();
  });

  it('F-11：放弃修改确认层接管焦点（aria-modal / 移入 / Tab 循环 / 归还）', async () => {
    openDialog();
    await createFlow();
    // 制造 dirty 后触发关闭 → 确认层出现
    fireEvent.change(screen.getByRole('textbox', { name: '流程名称' }), {
      target: { value: '改过的流程' },
    });
    const closer = screen.getByRole('button', { name: '关闭流程编排编辑器' });
    closer.focus();
    fireEvent.click(closer);
    const confirm = await screen.findByRole('alertdialog', { name: '放弃未保存的修改？' });
    expect(confirm.getAttribute('aria-modal')).toBe('true');
    const keep = screen.getByRole('button', { name: '继续编辑' });
    const discard = screen.getByRole('button', { name: '放弃修改' });
    // 焦点移入确认层的「继续编辑」
    await waitFor(() => expect(document.activeElement).toBe(keep));
    // Tab 循环只在确认层两个动作按钮之间
    fireEvent.keyDown(confirm, { key: 'Tab' });
    expect(document.activeElement).toBe(discard);
    fireEvent.keyDown(confirm, { key: 'Tab', shiftKey: true });
    expect(document.activeElement).toBe(keep);
    // 关闭确认层后焦点归还到触发关闭的元素
    fireEvent.click(keep);
    expect(screen.queryByRole('alertdialog', { name: '放弃未保存的修改？' })).toBeNull();
    await waitFor(() => expect(document.activeElement).toBe(closer));
  });

  it('超限就地拦截：主链加满 20 步后按钮禁用（AC-OR-19）', async () => {
    openDialog();
    await createFlow();
    const add = screen.getByRole('button', { name: '添加步骤' });
    for (let index = 0; index < 20; index++) fireEvent.click(add);
    expect((add as HTMLButtonElement).disabled).toBe(true);
  });
});

async function openDialogSafe() {
  const editor = new EditorDocument(application(), registry);
  openDialog(editor);
  return editor;
}
