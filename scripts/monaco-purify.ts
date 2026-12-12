import { createHash } from 'node:crypto';
import { existsSync, readFileSync, realpathSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join, relative, resolve, sep } from 'node:path';
import type { Plugin } from 'vite';

const wrapperPath = 'esm/vs/base/browser/domSanitize.js';
const oldSpecifier = './dompurify/dompurify.js';
const wrapperHash = '52ab050b0d10f6876809363d08324be5a90980d6158b1c0828d91c6f2acdcd4b';
const purifyHash = '28fc777156fb3fcd565e6cd6521743b8928191517ea795c8a86913bfd1c8b8d7';
const newVersion = '3.5.1';
const esmPath = './dist/purify.es.mjs';
const registryTarball = 'https://registry.npmjs.org/dompurify/-/dompurify-3.5.1.tgz';
const tarballIntegrity = 'sha512-9fRTM0QJhaSDzR2y4Ym59AW3J3wvNIsQrFQmDilCsExEA/Daks2t5UXh75tE38PB7v8S2/3+JP1UT89Zo9YvEg==';
const normalize = (path: string) => path.split(sep).join('/');

function check(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(`[dimlu-monaco-purify] ${message}`);
}

function checkHash(path: string, expected: string, description: string) {
  const actual = createHash('sha256').update(readFileSync(path)).digest('hex');
  check(actual === expected, `${description}: expected SHA-256 ${expected}, received ${actual}`);
}

// Temporary until an upstream Monaco upgrade fixes both its dependency and internal ESM copy.
export function monacoPurifyResolver(root: string): Plugin {
  const repo = realpathSync(root);
  const projectRequire = createRequire(join(repo, 'package.json'));
  const wrapper = realpathSync(projectRequire.resolve('monaco-editor/base/browser/domSanitize.js'));
  const monaco = realpathSync(join(repo, 'node_modules/monaco-editor'));
  check(monaco === join(repo, 'node_modules', 'monaco-editor'), 'Monaco package path changed');
  const oldFile = join(monaco, 'esm/vs/base/browser/dompurify/dompurify.js');
  check(wrapper === join(monaco, wrapperPath), 'Monaco wrapper path changed');
  const monacoPackage = JSON.parse(readFileSync(join(monaco, 'package.json'), 'utf8'));
  check(monacoPackage.name === 'monaco-editor' && monacoPackage.version === '0.57.0', 'expected monaco-editor@0.57.0');
  checkHash(wrapper, wrapperHash, 'Monaco wrapper');

  // Resolve from the actual importing Monaco package, including a nested npm install.
  // Use CJS resolution only to find the package directory; emit the verified browser ESM.
  const cjs = realpathSync(createRequire(wrapper).resolve('dompurify'));
  const purifyDir = dirname(dirname(cjs));
  const lockKey = normalize(relative(repo, purifyDir));
  check(
    lockKey === 'node_modules/dompurify' || lockKey === 'node_modules/monaco-editor/node_modules/dompurify',
    'DOMPurify package path changed',
  );
  check(cjs === join(purifyDir, 'dist/purify.cjs.js'), 'DOMPurify package entry path changed');
  const purifyPackage = JSON.parse(readFileSync(join(purifyDir, 'package.json'), 'utf8'));
  check(purifyPackage.name === 'dompurify' && purifyPackage.version === newVersion, `expected dompurify@${newVersion}`);
  check(purifyPackage.exports?.['.']?.import?.default === esmPath, 'DOMPurify browser ESM export path changed');
  const lock = JSON.parse(readFileSync(join(repo, 'package-lock.json'), 'utf8')).packages?.[lockKey];
  check(lock?.version === newVersion && lock.resolved === registryTarball && lock.integrity === tarballIntegrity, 'DOMPurify lock source, version or integrity is missing or unexpected');
  const installedEsm = join(purifyDir, esmPath);
  const purifyEsm = realpathSync(installedEsm);
  check(purifyEsm === installedEsm, 'DOMPurify ESM must not resolve through a symlink');
  checkHash(purifyEsm, purifyHash, 'DOMPurify ESM');

  return {
    name: 'dimlu-monaco-purify',
    enforce: 'pre',
    resolveId(source, importer) {
      const physicalImporter = importer?.split('?')[0];
      if (!physicalImporter || !/^(?:[A-Za-z]:[/\\]|\/)/.test(physicalImporter)) return null;
      const candidate = resolve(physicalImporter);
      if (!source.startsWith('./dompurify') || !candidate.endsWith(`${sep}domSanitize.js`)) return null;
      if (candidate === wrapper || (existsSync(candidate) && realpathSync(candidate) === wrapper)) {
        check(source === oldSpecifier, 'unexpected DOMPurify specifier in Monaco wrapper');
        return normalize(purifyEsm);
      }
      return null;
    },
    load(id) {
      const path = normalize(id.split('?')[0]);
      if (
        path === normalize(oldFile) ||
        (path.endsWith('/dompurify.js') && existsSync(path) && realpathSync(path) === oldFile)
      )
        this.error('unexpected load of Monaco\'s bundled DOMPurify');
      return null;
    },
  };
}
