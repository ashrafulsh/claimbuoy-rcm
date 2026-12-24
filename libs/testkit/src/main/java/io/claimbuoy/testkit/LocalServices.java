package io.claimbuoy.testkit;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.lifecycle.Startables;

public abstract class LocalServices
    implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  private final List<LocalService> needed;

  protected LocalServices(LocalService... needed) {
    this.needed = List.of(needed);
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    Startables.deepStart(needed.stream().map(LocalService::container)).join();
    String application = context.getEnvironment().getProperty("spring.application.name");
    Map<String, String> settings = new HashMap<>(SignedTokens.LOCAL.settings());
    settings.putAll(ServiceKeys.LOCAL.settingsFor(application));
    needed.forEach(service -> settings.putAll(service.settingsFor(application)));
    TestPropertyValues.of(settings).applyTo(context);
  }
}
