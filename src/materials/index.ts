import { RadioGroupMaterial, CheckboxGroupMaterial, groupContracts } from './groups';
import { DateMaterial, TimeMaterial, temporalContracts } from './temporal';
import { RateMaterial, rateContracts } from './rate';
import { SliderMaterial, sliderContracts } from './slider';
import { ColorPickerMaterial, colorPickerContracts } from './color-picker';
import { CascaderMaterial, cascaderContracts } from './cascader';
import { UploadMaterial, uploadContracts } from './upload';
import { RichTextMaterial, RichTextDisplayMaterial, richTextContracts } from './rich-text-material';
import {
  LayoutMaterial,
  FormMaterial,
  CardMaterial,
  ContainerMaterial,
  DividerMaterial,
  TabsMaterial,
  TabPanelMaterial,
  containerContracts,
} from './containers';
import { FieldArrayMaterial, fieldArrayContracts } from './field-array';
import {
  ImageMaterial,
  LinkMaterial,
  DescriptionsMaterial,
  ListMaterial,
  TableMaterial,
  PaginationMaterial,
  dataContracts,
} from './data';
import {
  DialogMaterial,
  DrawerMaterial,
  AlertMaterial,
  LoadingMaterial,
  feedbackContracts,
} from './feedback';
import type { ReactMaterials } from '../../packages/react-runtime/Renderer';
import { collectExtensions } from '../../packages/extension-sdk/src/collect.ts';
import { allowlist, resolved } from './extension-allowlist.generated.ts';

const builtinMaterials: ReactMaterials = {
  'ui.container': ContainerMaterial,
  'ui.layout': LayoutMaterial,
  'ui.form': FormMaterial,
  'ui.radioGroup': RadioGroupMaterial,
  'ui.checkboxGroup': CheckboxGroupMaterial,
  'ui.date': DateMaterial,
  'ui.time': TimeMaterial,
  'ui.rate': RateMaterial,
  'ui.slider': SliderMaterial,
  'ui.colorPicker': ColorPickerMaterial,
  'ui.cascader': CascaderMaterial,
  'ui.upload': UploadMaterial,
  'ui.richText': RichTextMaterial,
  'ui.richTextDisplay': RichTextDisplayMaterial,
  'ui.fieldArray': FieldArrayMaterial,
  'ui.card': CardMaterial,
  'ui.divider': DividerMaterial,
  'ui.tabs': TabsMaterial,
  'ui.tabPanel': TabPanelMaterial,
  'ui.image': ImageMaterial,
  'ui.link': LinkMaterial,
  'ui.descriptions': DescriptionsMaterial,
  'ui.list': ListMaterial,
  'ui.table': TableMaterial,
  'ui.pagination': PaginationMaterial,
  'ui.dialog': DialogMaterial,
  'ui.drawer': DrawerMaterial,
  'ui.alert': AlertMaterial,
  'ui.loading': LoadingMaterial,
};
const builtinContracts = {
  ...containerContracts,
  ...groupContracts,
  ...temporalContracts,
  ...rateContracts,
  ...sliderContracts,
  ...colorPickerContracts,
  ...cascaderContracts,
  ...uploadContracts,
  ...richTextContracts,
  ...fieldArrayContracts,
  ...dataContracts,
  ...feedbackContracts,
};

// 构建期聚合：未装扩展时 fast path 直接复用 builtin 原对象，渲染链零行为变化。
// allowlist / resolved 由构建期生成的同目录文件注入，运行时无 fetch、无远程 descriptor。
const collected = collectExtensions({ builtin: { materials: builtinMaterials, contracts: builtinContracts }, allowlist, resolved });
export const extendedMaterials: ReactMaterials = collected.materials;
export const extendedContracts = collected.contracts;
/** 供 bundle `ir.extensions["dimlu:extensions"]` 使用的签名声明（Descriptor 全字段，无 JS 源码）。 */
export const extensionDeclaration = collected.declaration;
