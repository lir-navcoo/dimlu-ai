package dev.dimlu.core.capability.domain;

/** 能力描述符（§6.3）：P1 capabilities 恒为空，只保留定义不建表不建 provider。 */
public record CapabilityDescriptor(String descriptorKey, String providerKey, String version) {}
