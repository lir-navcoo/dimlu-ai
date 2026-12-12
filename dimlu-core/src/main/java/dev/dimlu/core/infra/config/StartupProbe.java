package dev.dimlu.core.infra.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import dev.dimlu.core.storage.application.StorageProbeService;

/** 启动时执行 RustFS 能力探测；必需操作不支持则进程退出（AC-18/19、§7.2）。 */
@Component
public class StartupProbe implements ApplicationRunner {

    private final StorageProbeService service;

    public StartupProbe(StorageProbeService service) {
        this.service = service;
    }

    @Override
    public void run(ApplicationArguments args) {
        service.probeAtStartup();
    }
}
