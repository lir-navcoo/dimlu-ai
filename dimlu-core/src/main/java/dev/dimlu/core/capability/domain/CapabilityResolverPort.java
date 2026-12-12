package dev.dimlu.core.capability.domain;

/** 能力绑定端口（§6.3）：P1 无消费者，仅留接口不实现（G12）。 */
public interface CapabilityResolverPort {

    CapabilityDescriptor resolve(String descriptorKey);
}
