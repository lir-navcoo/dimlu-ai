/**
 * 数据模型列表页（P4-SPEC-CONSOLE §3.1 appAdmin.data）：读当前 active release bundle
 * 的 dimlu:dataModels 声明，展示已发布模型 + 行管理入口；草稿态模型不出现（AC-CN-13）。
 * 查询面板（§5.1 契约 C4）挂在本页下方。
 *
 * data.mode 注记（§5.2）：data.mode 是服务端 env（DIMLU_C2_DATA_MODE），无任何 API 暴露给
 * 浏览器——按「bundle/环境探测失败则不显示，不猜」条款，此处不渲染 demo caveat 文案，
 * 不伪造来源显示（登记于实现注记）。
 */
import { ConsoleLink as Link } from '../shared/ConsoleLink';
import { useReleaseDeclarations } from '../shared/useReleaseDeclarations';
import { ErrorBlock, EmptyBlock, LoadingRows } from '../shared/Notice';
import { QueryPanel } from './QueryPanel';

export function DataModelsPage({ appId }: { appId: string }) {
  const state = useReleaseDeclarations(appId);
  if (state.status === 'loading') return <LoadingRows label="正在读取已发布模型声明…" />;
  if (state.status === 'no-release') return <EmptyBlock>{state.message}</EmptyBlock>;
  if (state.status === 'error') return <ErrorBlock error={state.error} />;
  const models = state.declarations.dataModels?.models ?? [];
  return (
    <section className="admin-console-section" aria-label="数据模型">
      <h2>数据模型</h2>
      <p className="admin-console-note">
        模型清单来自当前 active release（草稿态模型不出现在数据后台）。
      </p>
      {models.length === 0 ? (
        <EmptyBlock>当前应用没有声明数据模型。模型在编辑器草稿的 dimlu:dataModels 中声明并发布后出现在这里。</EmptyBlock>
      ) : (
        <table className="admin-console-table">
          <thead>
            <tr>
              <th scope="col">模型 ID</th>
              <th scope="col">名称</th>
              <th scope="col">字段数</th>
              <th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            {models.map((model) => (
              <tr key={model.id}>
                <td>
                  <code>{model.id}</code>
                </td>
                <td>{model.title}</td>
                <td>{model.fields?.length ?? 0}</td>
                <td>
                  <Link href={`/admin/data/${encodeURIComponent(model.id)}`} appId={appId}>
                    管理数据行
                  </Link>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

/** 查询面板独立挂载点（模型页内嵌，data:read 三值可见）。 */
export function DataQuerySection({ appId }: { appId: string }) {
  const state = useReleaseDeclarations(appId);
  if (state.status !== 'ready') return null;
  return <QueryPanel appId={appId} declarations={state.declarations} />;
}
