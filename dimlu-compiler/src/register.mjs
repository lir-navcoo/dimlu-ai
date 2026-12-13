// Node 运行时入口钩子：把 CSS 导入 stub 成空模块。
// 语义权威（src/materials/*.tsx）带 `import './x.css'`（Vite 端合法），
// Node 侧编译路径不需要样式，这里按 §5.4「只 import 契约集」的最小处理放行。
import { registerHooks } from 'node:module';

registerHooks({
  load(url, context, nextLoad) {
    if (new URL(url).pathname.endsWith('.css')) {
      return { format: 'module', source: '', shortCircuit: true };
    }
    return nextLoad(url, context);
  },
});
