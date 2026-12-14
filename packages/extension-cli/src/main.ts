#!/usr/bin/env -S node --experimental-strip-types
// dimlu-ext CLI 入口：命令实现在 commands.ts（纯函数），本文件只解析 argv 与设置退出码。
import { buildCommand, initCommand, previewCommand, validateCommand } from './commands.ts';

const [command, ...args] = process.argv.slice(2);

async function main(): Promise<void> {
  switch (command) {
    case 'init': {
      const result = initCommand(args[0] ?? './my-dimlu-material');
      process.stdout.write(`${result.output}\n`);
      process.exitCode = result.ok ? 0 : 1;
      return;
    }
    case 'validate': {
      const result = validateCommand(args[0] ?? '.');
      process.stdout.write(`${result.output}\n`);
      process.exitCode = result.ok ? 0 : 1;
      return;
    }
    case 'build': {
      const result = buildCommand(args[0] ?? '.');
      process.stdout.write(`${result.output}\n`);
      process.exitCode = result.ok ? 0 : 1;
      return;
    }
    case 'preview': {
      const result = await previewCommand(args[0] ?? '.', args[1]);
      process.stdout.write(`${result.output}\n`);
      process.exitCode = result.ok ? 0 : 1;
      return;
    }
    default:
      process.stderr.write(
        'dimlu-ext <init|validate|build|preview> [目录] [宿主URL]\n' +
          '例：node --experimental-strip-types packages/extension-cli/src/main.ts init ./demo-material\n',
      );
      process.exitCode = 2;
  }
}

await main();
