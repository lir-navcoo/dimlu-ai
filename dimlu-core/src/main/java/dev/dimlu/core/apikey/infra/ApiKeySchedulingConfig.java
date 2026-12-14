package dev.dimlu.core.apikey.infra;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** last_used_at 批量落库的调度开关（P4-SPEC §5.3 坑 2）。只装配，不含业务逻辑。 */
@Configuration
@EnableScheduling
public class ApiKeySchedulingConfig {
}
