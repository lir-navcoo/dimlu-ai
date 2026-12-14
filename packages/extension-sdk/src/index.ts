// @dimlu/extension-sdk 公共入口：只导出类型/契约/构建期工具，无网络与数据能力。
export * from './types.ts';
export { defineMaterial, defineExtension, useBinding, BindingProvider, materialMeta } from './define.ts';
export { collectExtensions, collectExtensionsResult, ExtensionCollectError, withExtensionDeclaration } from './collect.ts';
export { assembleApplication, type AssembledApplication, type ApplicationLike } from './assembly.ts';
export { BUILTIN_MATERIAL_TYPES } from './builtin-types.ts';
export { extensionAssetUrl, verifyExtensionHash, assertExtensionReady, ExtensionLoadError } from './loader.ts';
export * as policy from './policy/index.ts';
