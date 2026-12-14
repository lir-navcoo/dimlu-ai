// SDK 只提供类型与契约构造（P4-SPEC §7.1）。
// 能力最小化：本文件不导出 fetch / API client / tenant / token 任何入口。
import { createContext, createElement, useContext, type ComponentType, type ReactNode } from 'react';
import type { ComponentContract } from '../../runtime/registry';
import type { ExtensionDescriptor } from './types.ts';

/**
 * 宿主注入的字段绑定 context。扩展物料只读宿主喂进来的数据（§8.1），
 * 不自行取数；宿主可用 BindingProvider 包裹画布，或直接用 props 传值。
 */
const BindingContext = createContext<Readonly<Record<string, unknown>>>(Object.freeze({}));

export function BindingProvider({
  value,
  children,
}: {
  value: Readonly<Record<string, unknown>>;
  children: ReactNode;
}) {
  return createElement(BindingContext.Provider, { value }, children);
}

export function useBinding<T extends Readonly<Record<string, unknown>> = Record<string, unknown>>(): Readonly<T> {
  return useContext(BindingContext) as Readonly<T>;
}

const MATERIAL_META = '__dimluMaterial' as const;

/** 声明一个物料：返回原组件（附加只读元数据），渲染链零适配。 */
export function defineMaterial<P>(
  type: string,
  render: ComponentType<P>,
  contract: ComponentContract,
): ComponentType<P> {
  return Object.assign(render, {
    [MATERIAL_META]: Object.freeze({ type, contract }),
  }) as ComponentType<P>;
}

/** 读取 defineMaterial 附着的物料元数据（构建期装配 registry 使用）。 */
export function materialMeta(component: ComponentType<any>) {
  return (component as unknown as Record<string, unknown>)[MATERIAL_META] as
    | { type: string; contract: ComponentContract }
    | undefined;
}

/** 声明一个扩展包：不做运行时校验（外部输入在 CLI / 构建期边界校验，§9.4）。 */
export function defineExtension<D extends ExtensionDescriptor>(descriptor: D): D {
  return Object.freeze({ ...descriptor });
}
