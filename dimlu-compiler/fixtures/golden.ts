// golden 对拍 fixture 集（P3-SPEC §11 AC-11 / §13.5）。
// 用例全部从既有前端测试用例转写（tests/schema.test.ts、form.test.ts、data-source-schema.test.ts、
// node-logic.test.ts、application-methods.test.ts、shared-data-sources.test.tsx），
// 只转写文档数据，不新发明校验场景。
// 转写时把前端测试为隔离而自建的 test registry（test.box / api.people）映射到生产契约集
// （ui.container / demo.peopleQuery 等）——服务的 registry 就是生产契约集（src/materials.tsx），
// golden 必须在生产 registry 上对拍，否则服务永远无法复现该诊断。
// 语义权威（前端侧参照）：packages/schema/validate.ts + src/materials.tsx 的 registry。
import type { ApplicationSchema, Json, NodeSchema, Value } from '../../packages/schema/types.ts';
import { registry } from '../../src/materials.tsx';
import { exampleApplication } from '../../tests/fixtures/examples.ts';
import { flatFormApplication } from '../../tests/flat-form-fixture.ts';
import { actionExample } from '../../tests/fixtures/action-example.ts';
import { purchaseManagementExample } from '../../src/purchase-management-example.ts';

export interface GoldenFixture {
  name: string;
  document: ApplicationSchema;
  /** 正向用例：期望诊断为空。 */
  expectEmpty?: boolean;
  /** 反向用例：期望诊断中至少出现这些 code（转写自前端测试断言）；缺省只断言非空。 */
  expectCodes?: string[];
}

/** 服务与前端共用同一 registry 构造（生产契约集，P3-SPEC §5.4）。 */
export const goldenRegistry = registry;

const lit = (value: Json): Value => ({ kind: 'literal', value });
const expr = (source: string): Value => ({ kind: 'expression', language: 'javascript', source });

// —— tests/node-logic.test.ts 的用例构件（test.box → ui.text 映射；value 为 json 类型，可承载表达式） ——
const loop = (item = 'row', index?: string): NonNullable<NodeSchema['repeat']> => ({
  items: lit([{ id: 'a' }]),
  item,
  ...(index ? { index } : {}),
  key: expr(`scope[${JSON.stringify(item)}].id`),
});
const box = (id: string, patch: Partial<NodeSchema> = {}): NodeSchema => ({
  id,
  component: 'ui.text',
  props: { value: lit('占位') },
  ...patch,
});
function logicApp(nodes: NodeSchema[]): ApplicationSchema {
  return {
    schemaVersion: '0.1.0',
    id: 'logic',
    title: 'Logic',
    entryPageId: 'page',
    dependencies: {
      components: { 'ui.text': '1.0.0', 'ui.container': '1.0.0' },
      actions: { 'state.set': '1.0.0' },
    },
    pages: [
      {
        id: 'page',
        title: 'Logic',
        state: [
          { id: 'shown', type: 'boolean', initial: true },
          { id: 'rows', type: 'array', initial: [] },
          { id: 'text', type: 'string', initial: '' },
        ],
        children: nodes,
      },
    ],
  };
}

// —— tests/data-source-schema.test.ts 的用例构件（api.people → demo.peopleQuery 映射） ——
// demo.peopleQuery（生产 registry）：input { query: string, required }，output 'object'。
const sourcesBase: ApplicationSchema = {
  schemaVersion: '0.1.0',
  id: 'sources',
  title: 'sources',
  entryPageId: 'page',
  dependencies: {
    components: { 'ui.text': '1.0.0' },
    actions: { 'data.execute': '1.0.0' },
    transports: { 'demo.peopleQuery': '1.0.0' },
  },
  pages: [
    {
      id: 'page',
      title: 'page',
      state: [],
      dataSources: [
        {
          id: 'people',
          kind: 'query',
          transport: 'demo.peopleQuery',
          input: { query: { kind: 'literal', value: '' } },
          initial: { rows: [], total: 0 },
        },
      ],
      children: [],
    },
  ],
};

// —— tests/shared-data-sources.test.tsx 的用例构件（逐字转写；demo.purchasesQuery 在生产 registry 内） ——
const sharedQuery = {
  id: 'shared.purchases',
  kind: 'query',
  transport: 'demo.purchasesQuery',
  input: {
    query: { kind: 'literal', value: '' },
    page: { kind: 'literal', value: 1 },
    pageSize: { kind: 'literal', value: 5 },
    sortKey: { kind: 'literal', value: '' },
    sortDirection: { kind: 'literal', value: '' },
  },
  initial: { items: [], total: 0, page: 1, pageSize: 5, sort: null },
};
function sharedApp(shared: unknown[], pageSources: unknown[]): ApplicationSchema {
  const schema = structuredClone(purchaseManagementExample);
  schema.sharedDataSources = shared as ApplicationSchema['sharedDataSources'];
  (schema.pages[0].dataSources ??= []).push(
    ...(pageSources as NonNullable<ApplicationSchema['pages'][number]['dataSources']>),
  );
  return schema;
}

const fixtures: GoldenFixture[] = [];

// —— A. tests/schema.test.ts ——
{
  const app = structuredClone(exampleApplication);
  app.extensions!['my-company:extra'] = { revision: 3, tags: ['a'] };
  fixtures.push({ name: 'example-namespaced-extension', document: app, expectEmpty: true });

  const badVersion = structuredClone(exampleApplication);
  (badVersion as { schemaVersion: string }).schemaVersion = '2.0.0';
  badVersion.extensions = { unknown: 1 };
  fixtures.push({ name: 'unsupported-schema-version-and-unknown-extension', document: badVersion, expectCodes: [] });

  const refs = structuredClone(exampleApplication);
  refs.dependencies.components['ui.input'] = '2.0.0';
  refs.pages[0].state[0].initial = 7;
  refs.pages[0].children[0].props.value = { kind: 'stateRef', stateId: 'missing' };
  refs.pages[0].children[0].props.typo = { kind: 'literal', value: true };
  fixtures.push({
    name: 'dependency-version-state-type-state-missing-prop-unknown',
    document: refs,
    expectCodes: ['dependency.version', 'state.type', 'state.missing', 'prop.unknown'],
  });

  const duplicate = structuredClone(exampleApplication);
  const card = duplicate.pages[2].children[2];
  card.slots!.body.children[0].id = card.id;
  card.slots!.header.params.push('secret');
  fixtures.push({ name: 'duplicate-id-and-slot-param', document: duplicate, expectCodes: ['id.duplicate', 'slot.param'] });

  const eventScope = structuredClone(exampleApplication);
  eventScope.pages[0].children[0].props.value = expr('event.target.value');
  fixtures.push({ name: 'event-outside-action-inputs', document: eventScope, expectCodes: ['event.scope'] });

  const slots = structuredClone(exampleApplication);
  Object.assign(slots.pages[2].children[2].slots!, { constructor: { params: [], children: [] } });
  const repeat = slots.pages[1].children.find((node) => node.repeat)!.repeat!;
  repeat.item = 'index';
  delete repeat.index;
  fixtures.push({ name: 'inherited-slot-name-and-index-collision', document: slots, expectCodes: ['slot.unknown', 'scope.invalid'] });
}

// —— B. tests/form.test.ts（form schema contracts 三例拆分为 6 条；form.test 用 flatFormApplication） ——
{
  const collision = structuredClone(flatFormApplication);
  const fields = collision.pages[0].forms![0].fields;
  fields[1].path = ['name', 'child'];
  fields[1].initial = 'bad';
  fields[1].rules = [{ kind: 'pattern', value: '[', message: 'bad' }];
  collision.pages[0].children[0].props.title = { kind: 'fieldRef', formId: 'missing', fieldId: 'bad' };
  fixtures.push({
    name: 'field-path-collision-and-invalid-rules',
    document: collision,
    expectCodes: ['field.path', 'field.type', 'rule.type', 'rule.pattern', 'form.missing', 'field.missing'],
  });

  const stateCond = structuredClone(flatFormApplication);
  stateCond.pages[0].forms![0].fields[0].when = { kind: 'stateRef', stateId: 'result' };
  fixtures.push({ name: 'field-when-nonboolean-stateRef', document: stateCond, expectCodes: ['logic.type'] });

  const fieldCond = structuredClone(flatFormApplication);
  fieldCond.pages[0].forms![0].fields[0].when = { kind: 'fieldRef', formId: 'purchase', fieldId: 'quantity' };
  fixtures.push({ name: 'field-when-nonboolean-fieldRef', document: fieldCond, expectCodes: ['logic.type'] });

  const eventCond = structuredClone(flatFormApplication);
  eventCond.pages[0].forms![0].fields[0].when = expr('event.checked');
  fixtures.push({ name: 'field-when-event-scope', document: eventCond, expectCodes: ['event.scope'] });

  const scopeCond = structuredClone(flatFormApplication);
  scopeCond.pages[0].forms![0].fields[0].when = expr('scope.row.visible');
  fixtures.push({ name: 'field-when-scope-in-standalone-condition', document: scopeCond, expectCodes: ['form.rule'] });

  const bindings = structuredClone(flatFormApplication);
  const page = bindings.pages[0];
  page.forms!.push({
    id: 'other',
    fields: [{ id: 'x', path: ['x'], type: 'string', label: 'X', initial: '' }],
  });
  page.forms![0].fields[0].when = expr("forms.other.values.x === ''");
  const node = page.children[2].children![0];
  node.props.value = { kind: 'literal', value: 'duplicate source' };
  node.field!.fieldId = 'quantity';
  fixtures.push({ name: 'conflicting-bindings-and-cross-form-rules', document: bindings, expectCodes: ['field.binding', 'form.rule'] });
}

// —— C. tests/data-source-schema.test.ts ——
{
  fixtures.push({ name: 'sources-base-valid', document: structuredClone(sourcesBase), expectEmpty: true });

  const old = structuredClone(sourcesBase);
  delete old.pages[0].dataSources;
  delete old.dependencies.transports;
  fixtures.push({ name: 'sources-backward-compatible-document', document: old, expectEmpty: true });

  const unknown = structuredClone(sourcesBase);
  unknown.pages[0].dataSources![0].transport = 'missing';
  fixtures.push({ name: 'source-transport-missing', document: unknown, expectCodes: ['transport.missing'] });

  const version = structuredClone(sourcesBase);
  version.dependencies.transports!['demo.peopleQuery'] = '2.0.0';
  fixtures.push({ name: 'source-transport-version-mismatch', document: version, expectCodes: ['dependency.version'] });

  const initial = structuredClone(sourcesBase);
  initial.pages[0].dataSources![0].initial = [];
  fixtures.push({ name: 'source-initial-type-mismatch', document: initial, expectCodes: ['source.type'] });

  const invalidInput = structuredClone(sourcesBase);
  invalidInput.pages[0].dataSources![0].input.query = { kind: 'literal', value: 12 };
  fixtures.push({ name: 'source-input-literal-type-mismatch', document: invalidInput, expectCodes: ['source.type'] });

  const eventInput = structuredClone(sourcesBase);
  eventInput.pages[0].dataSources![0].input.query = expr('event.target.value');
  fixtures.push({ name: 'source-input-forbids-event', document: eventInput });

  const scopeInput = structuredClone(sourcesBase);
  scopeInput.pages[0].dataSources![0].input.query = expr('scope.row.name');
  fixtures.push({ name: 'source-input-forbids-scope', document: scopeInput });

  const unreactive = structuredClone(sourcesBase);
  unreactive.pages[0].forms = [
    {
      id: 'edit',
      fields: [
        {
          id: 'name',
          path: ['name'],
          label: 'name',
          type: 'string',
          initial: '',
          when: expr('sources.people.loading'),
        },
      ],
    },
  ];
  fixtures.push({ name: 'form-rule-forbids-unreactive-source-read', document: unreactive, expectCodes: ['form.rule'] });

  const directBinding = structuredClone(sourcesBase);
  directBinding.pages[0].children = [
    {
      id: 'text',
      component: 'ui.input',
      props: { label: { kind: 'literal', value: '姓名' }, value: { kind: 'dataRef', sourceId: 'people' } },
    },
  ];
  fixtures.push({ name: 'dataref-direct-binding-type-mismatch', document: directBinding, expectCodes: ['source.type'] });

  const unknownRef = structuredClone(sourcesBase);
  unknownRef.pages[0].children = [
    {
      id: 'text',
      component: 'ui.input',
      props: { label: { kind: 'literal', value: '姓名' }, value: { kind: 'dataRef', sourceId: 'unknown' } },
    },
  ];
  fixtures.push({ name: 'dataref-unknown-source', document: unknownRef, expectCodes: ['source.missing'] });
}

// —— D. tests/node-logic.test.ts（静态非法 8 条 + 动态兼容 4 条） ——
{
  fixtures.push({ name: 'logic-when-literal-number', document: logicApp([box('target', { when: lit(1) })]) });
  fixtures.push({ name: 'logic-repeat-items-literal-number', document: logicApp([box('target', { repeat: { ...loop(), items: lit(1) } })]) });
  fixtures.push({ name: 'logic-repeat-key-literal-boolean', document: logicApp([box('target', { repeat: { ...loop(), key: lit(false) } })]) });
  fixtures.push({ name: 'logic-props-scope-missing', document: logicApp([box('target', { props: { value: expr('scope.missing.id') } })]) });
  fixtures.push({ name: 'logic-when-scope-missing', document: logicApp([box('target', { when: expr('scope.missing.enabled') })]) });
  fixtures.push({ name: 'logic-repeat-items-scope-unknown-path', document: logicApp([box('target', { repeat: { ...loop(), items: expr('scope.row.children') } })]) });
  fixtures.push({ name: 'logic-repeat-key-scope-missing', document: logicApp([box('target', { repeat: { ...loop(), key: expr('scope.missing.id') } })]) });
  fixtures.push({
    name: 'logic-action-input-scope-missing',
    document: logicApp([
      box('target', {
        on: {
          onClick: [
            {
              id: 'call',
              action: 'state.set',
              input: { stateId: lit('text'), value: expr('scope.missing.id') },
            },
          ],
        },
      }),
    ]),
  });

  for (const [name, source] of [
    ['dynamic-bracket-string-concat', 'scope[String("row")].id'],
    ['dynamic-string-scope-call', 'String(scope)'],
    ['dynamic-scope-member-index', 'scope[scope.row.key]'],
  ] as const) {
    fixtures.push({
      name,
      document: logicApp([box('target', { repeat: loop(), props: { value: expr(source) } })]),
      expectEmpty: true,
    });
  }
  fixtures.push({
    name: 'dynamic-nested-repeat-items-children',
    document: logicApp([
      // 外层容器节点（ui.container 接收 children），内层 ui.text 承载动态表达式
      {
        id: 'outer',
        component: 'ui.container',
        props: {},
        repeat: loop(),
        children: [box('target', { repeat: { ...loop(), items: expr('scope.row.children') } })],
      } as NodeSchema,
    ]),
    expectEmpty: true,
  });
}

// —— E. tests/application-methods.test.ts ——
{
  const broken = structuredClone(actionExample);
  broken.methods = [
    { id: 'duplicate', title: 'One', source: 'return (' },
    { id: 'duplicate', title: 'Two', source: 'return input.payload;' },
  ];
  fixtures.push({ name: 'method-invalid-js-and-duplicate-id', document: broken, expectCodes: ['method.compile', 'method.id'] });

  const escape = structuredClone(actionExample);
  escape.methods = [{ id: 'escape', title: 'Escape', source: 'return window.document.title;' }];
  fixtures.push({ name: 'method-host-capability-escape', document: escape, expectCodes: ['method.compile'] });

  const valid = structuredClone(actionExample);
  valid.pages[0].state.push(
    { id: 'methodResult', type: 'string', initial: '' },
    { id: 'methodSideEffect', type: 'string', initial: '' },
  );
  valid.methods = [
    {
      id: 'format-label',
      title: '格式化标签',
      inputType: 'object',
      outputType: 'string',
      source:
        "context.setState('methodSideEffect', input.payload.label); return input.payload.label.toUpperCase();",
    },
  ];
  fixtures.push({ name: 'method-valid-format-label', document: valid, expectEmpty: true });
}

// —— F. 表达式 / page actionCode 编译与动作输出类型（§3.2/§3.3 补充面） ——
{
  const invalidExpr = structuredClone(exampleApplication);
  invalidExpr.pages[0].children[0].props.value = expr('this is (( broken');
  fixtures.push({ name: 'expression-invalid-syntax', document: invalidExpr, expectCodes: ['expression.invalid'] });

  const brokenCode = structuredClone(actionExample);
  brokenCode.pages[0].actionCode = { source: 'function broken( {' };
  fixtures.push({ name: 'page-action-code-not-compilable', document: brokenCode, expectCodes: ['page.action.compile'] });

  const output = structuredClone(exampleApplication);
  output.pages[0].onEnter = [
    {
      id: 's',
      action: 'state.set',
      input: { stateId: lit('result'), value: lit('x') },
      resultTo: 'result',
    },
  ];
  fixtures.push({ name: 'action-output-undeclared-result', document: output, expectCodes: ['action.output'] });
}

// —— G. tests/shared-data-sources.test.tsx ——
{
  fixtures.push({
    name: 'shared-source-valid-page-ref',
    document: sharedApp([sharedQuery], [
      {
        id: 'sharedView',
        ref: 'shared.purchases',
        input: { query: { kind: 'stateRef', stateId: 'query' } },
      },
    ]),
    expectEmpty: true,
  });
  fixtures.push({
    name: 'shared-source-ref-missing',
    document: sharedApp([], [{ id: 'sharedView', ref: 'shared.purchases', input: {} }]),
    expectCodes: ['source.ref'],
  });
  fixtures.push({
    name: 'shared-source-ref-declares-transport',
    document: sharedApp([sharedQuery], [
      {
        id: 'sharedView',
        ref: 'shared.purchases',
        transport: 'demo.purchasesQuery',
        kind: 'query',
        input: {},
        initial: null,
      },
    ]),
    expectCodes: ['shape.oneOf'],
  });
  fixtures.push({
    name: 'shared-source-duplicate-id',
    document: sharedApp([sharedQuery, { ...sharedQuery }], []),
    expectCodes: ['source.id'],
  });
  {
    const undeclared = sharedApp([sharedQuery], []);
    delete undeclared.dependencies.transports!['demo.purchasesQuery'];
    fixtures.push({
      name: 'shared-source-transport-dependency-undeclared',
      document: undeclared,
      expectCodes: ['dependency.undeclared'],
    });
  }
}

export const goldenFixtures: GoldenFixture[] = fixtures;
