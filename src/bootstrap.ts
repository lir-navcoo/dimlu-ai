function hideFirstShell() {
  const first = document.getElementById('first-shell');
  if (first) first.hidden = true;
}

/** Keep the pre-rendered shell until React has actually committed into #root. */
function dismissFirstShellWhenReady() {
  const first = document.getElementById('first-shell');
  if (!first || first.hidden) return;
  const root = document.getElementById('root');
  if (!root || root.childElementCount > 0) {
    hideFirstShell();
    return;
  }
  if (typeof MutationObserver === 'undefined') {
    window.setTimeout(hideFirstShell, 0);
    return;
  }
  const observer = new MutationObserver(() => {
    if (root.childElementCount > 0) {
      observer.disconnect();
      hideFirstShell();
    }
  });
  observer.observe(root, { childList: true });
  // Fail-safe: never leave a stale shell over an empty root forever.
  window.setTimeout(() => {
    observer.disconnect();
    hideFirstShell();
  }, 8000);
}

function showStartupFailure(error: unknown) {
  hideFirstShell();
  const shell = document.getElementById('startup-status');
  if (!shell) return;
  const title = shell.querySelector<HTMLElement>('#startup-title');
  const message = shell.querySelector<HTMLElement>('#startup-message');
  const details = shell.querySelector<HTMLElement>('#startup-details');
  const retry = shell.querySelector<HTMLButtonElement>('#startup-retry');
  if (!title || !message || !details || !retry) return;
  shell.hidden = false;
  shell.setAttribute('role', 'alert');
  title.textContent = '应用启动失败';
  message.textContent = '界面未能正常启动。请重试；本地项目数据保持不变。';
  details.textContent = error instanceof Error ? `${error.name}: ${error.message}` : String(error);
  details.hidden = false;
  retry.hidden = false;
}

/** Keep this entry independent of React and the entire application module graph. */
export async function startApplication(
  shell: HTMLElement,
  load: () => Promise<unknown>,
  reload: () => void,
): Promise<boolean> {
  const retry = shell.querySelector<HTMLButtonElement>('#startup-retry')!;
  retry.addEventListener('click', reload);
  try {
    // Dynamic import rejects on module fetch, parsing and static dependency linking errors.
    await load();
    shell.hidden = true;
    dismissFirstShellWhenReady();
    return true;
  } catch (error) {
    showStartupFailure(error);
    return false;
  }
}

const shell = document.getElementById('startup-status');
if (shell)
  void startApplication(
    shell,
    () => import('./main'),
    () => window.location.reload(),
  );
