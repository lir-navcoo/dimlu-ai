import { lazy, Suspense } from 'react';
import {
  FieldFrame,
  HiddenFieldValue,
  useMaterialValue,
  boolProp,
  requiredText,
  textProp,
  type Contracts,
  type FieldPresentation,
} from './shared';
import { textStyle } from './style';
import { RichTextView } from './rich-text-view';

export interface RichTextMaterialProps extends FieldPresentation {
  value: string;
  onValueChange?: (value: string) => void;
  placeholder?: string;
}

function RichTextEditorFallback({
  value,
  failed = false,
  ...field
}: RichTextMaterialProps & { failed?: boolean }) {
  return (
    <FieldFrame {...field}>
      {() => (
        <div className="plate-rich-text plate-rich-text-static" style={textStyle(field.style)}>
          <p role={failed ? 'alert' : 'status'}>
            {failed ? '富文本编辑器加载失败，请刷新后重试。' : '正在加载富文本编辑器…'}
          </p>
          <RichTextView html={value ?? ''} />
          <HiddenFieldValue name={field.name} value={value ?? ''} />
        </div>
      )}
    </FieldFrame>
  );
}

// Keep the registration and static view synchronous; only editable instances need Plate.
const RichTextEditor = lazy(() => import('./rich-text').then(
  ({ RichTextEditor }) => ({ default: RichTextEditor }),
  () => ({ default: (props: RichTextMaterialProps) => <RichTextEditorFallback {...props} failed /> }),
));

export function RichTextMaterial({ value, onValueChange, placeholder, ...field }: RichTextMaterialProps) {
  const [html, change] = useMaterialValue(value, onValueChange);
  if (field.readOnly) return <RichTextDisplayMaterial {...field} value={html} />;
  return (
    <Suspense fallback={<RichTextEditorFallback {...field} value={html} />}>
      <RichTextEditor {...field} value={html} placeholder={placeholder} onValueChange={change} />
    </Suspense>
  );
}

export function RichTextDisplayMaterial({ value, ...field }: RichTextMaterialProps) {
  return (
    <FieldFrame {...field}>
      {() => (
        <div className="plate-rich-text plate-rich-text-static" style={textStyle(field.style)}>
          <RichTextView html={value ?? ''} />
        </div>
      )}
    </FieldFrame>
  );
}

export const richTextContracts: Contracts = {
  'ui.richTextDisplay': {
    version: '1.0.0',
    props: {
      label: requiredText,
      value: { ...textProp, required: true },
      hint: textProp,
    },
    events: ['onClick'],
    validateProps: (props) =>
      props.value !== undefined && typeof props.value !== 'string'
        ? ['value 必须为 HTML 文本']
        : [],
  },
  'ui.richText': {
    version: '1.0.0',
    field: { type: 'string', valueProp: 'value', changeEvent: 'onValueChange' },
    props: {
      label: requiredText,
      value: { ...textProp, required: true },
      placeholder: textProp,
      hint: textProp,
      disabled: boolProp,
      readOnly: boolProp,
      required: boolProp,
    },
    events: ['onValueChange', 'onBlur', 'onClick'],
    validateProps: (props) =>
      props.value !== undefined && typeof props.value !== 'string'
        ? ['value 必须为 HTML 文本']
        : [],
  },
};
