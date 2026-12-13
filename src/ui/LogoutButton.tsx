import { useState } from 'react';
import { LogOut } from 'lucide-react';
import { Button, Tip } from './primitives';
import { logout } from '../api/auth';
import { defaultApiClient } from '../api/client';
import { hasSession, redirectToLogin } from '../api/auth-token';

/**
 * 登出按钮（P2-SPEC-JWT §4.2 #18）。
 * 显隐由会话状态决定（hasSession）：env 模式无内存 token，不渲染，零影响。
 * 登出无损、幂等：无确认弹层；logout() 的 finally 保证网络失败也清本地凭证，
 * 之后复用 redirectToLogin 记回跳地址并跳 /login，不因后端不可达卡在会话里。
 */
export function LogoutButton() {
  const [pending, setPending] = useState(false);
  if (!hasSession()) return null;
  const onLogout = async () => {
    if (pending) return;
    setPending(true);
    try {
      await logout(defaultApiClient);
    } catch {
      // 幂等登出：服务端不可达不阻塞本地会话清理与跳转
    }
    setPending(false);
    redirectToLogin(); // 先记回跳地址再跳 /login；重新登录后回到当前路径
  };
  return (
    <Tip content={pending ? '正在退出…' : '退出登录'} side="bottom">
      <Button
        variant="ghost"
        aria-label="退出登录"
        aria-busy={pending || undefined}
        disabled={pending}
        onClick={() => void onLogout()}
      >
        <LogOut size={14} aria-hidden="true" />
      </Button>
    </Tip>
  );
}
