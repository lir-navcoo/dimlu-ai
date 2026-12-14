// 最小可运行物料（material-starter 模板）。
// 纯渲染：只读宿主 props / useBinding() 注入的数据，不发网络请求、不读存储。
import { BarChart3 } from 'lucide-react';
import { defineMaterial } from '@dimlu/extension-sdk';

export const AcmeChartMaterial = defineMaterial(
  'ui.acmeChart',
  function AcmeChart({ title, value }: { title: string; value: number }) {
    const safeValue = typeof value === 'number' && Number.isFinite(value) ? value : 0;
    return (
      <div className="acme-chart" data-material="ui.acmeChart">
        <BarChart3 size={16} aria-hidden="true" />
        <span>{title}</span>
        <strong>{safeValue}</strong>
      </div>
    );
  },
  {
    version: '1.0.0',
    props: {
      title: { type: 'string', required: true },
      value: { type: 'number', required: true },
    },
    events: [],
  },
);

export const materials = { 'ui.acmeChart': AcmeChartMaterial };
