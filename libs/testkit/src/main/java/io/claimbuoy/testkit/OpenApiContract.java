package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.platform.web.Operation;
import io.claimbuoy.platform.web.Operations;
import io.claimbuoy.platform.web.Permissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.ToStringConsumer;
import org.testcontainers.containers.startupcheck.IndefiniteWaitOneShotStartupCheckStrategy;
import org.testcontainers.utility.MountableFile;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "server.max-http-request-header-size=256KB")
public abstract class OpenApiContract {

  private static final String CONTRACT = "/contract.yaml";
  private static final String SETTINGS = "/schemathesis.toml";
  private static final String HOST = "host.docker.internal";
  private static final List<String> COMMAND =
      List.of(
          "--config-file=" + SETTINGS,
          "run",
          CONTRACT,
          "--checks=all",
          "--max-examples=100",
          "--seed=1",
          "--no-color");

  @LocalServerPort private int port;

  @Value("${spring.application.name}")
  private String service;

  @Autowired private Operations operations;

  protected String tokenOf(String role) {
    return SignedTokens.LOCAL.person(UUID.randomUUID(), UUID.randomUUID(), role);
  }

  @Test
  void answersToATenantFollowTheContract() {
    answersFollowTheContractFor(Permissions.TENANT_ADMIN);
  }

  protected final void answersFollowTheContractFor(String role) {
    check(tokenOf(role), allowed(role));
  }

  @Test
  void answersToThePlatformFollowTheContract() {
    check(SignedTokens.LOCAL.platformAdmin(), allowed(Permissions.PLATFORM_ADMIN));
  }

  @Test
  void answersToAServiceFollowTheContract() {
    List<Operation> internal = operations.all().stream().filter(Operation::isInternal).toList();
    if (!internal.isEmpty()) {
      check(SignedTokens.LOCAL.service(internal.getFirst().callers().getFirst()), internal);
    }
  }

  private List<Operation> allowed(String role) {
    Set<String> permissions = Permissions.load().of(List.of(role));
    return operations.all().stream()
        .filter(operation -> !operation.isInternal())
        .filter(
            operation -> operation.isForEverybody() || permissions.contains(operation.permission()))
        .toList();
  }

  private void check(String token, List<Operation> chosen) {
    if (chosen.isEmpty()) {
      return;
    }
    List<String> command = new ArrayList<>(COMMAND);
    command.add("--url=http://" + HOST + ":" + port);
    command.add("--header=Authorization: Bearer " + token);
    chosen.forEach(operation -> command.add("--include-operation-id=" + operation.id()));
    ToStringConsumer output = new ToStringConsumer();
    try (GenericContainer<?> schemathesis = schemathesis(output, command)) {
      schemathesis.start();
      assertThat(schemathesis.getCurrentContainerInfo().getState().getExitCodeLong())
          .as(output.toUtf8String())
          .isZero();
    } catch (RuntimeException failedRun) {
      throw new AssertionError(output.toUtf8String(), failedRun);
    }
  }

  private GenericContainer<?> schemathesis(ToStringConsumer output, List<String> command) {
    return new GenericContainer<>(PinnedImages.named("SCHEMATHESIS", "schemathesis/schemathesis"))
        .withCopyFileToContainer(
            MountableFile.forHostPath(
                PinnedImages.REPOSITORY.resolve("contracts/openapi/" + service + ".yaml")),
            CONTRACT)
        .withCopyFileToContainer(
            MountableFile.forHostPath(
                PinnedImages.REPOSITORY.resolve("contracts/schemathesis.toml")),
            SETTINGS)
        .withExtraHost(HOST, "host-gateway")
        .withCommand(command.toArray(String[]::new))
        .withLogConsumer(output)
        .withStartupAttempts(1)
        .withStartupTimeout(Duration.ofMinutes(3))
        .withStartupCheckStrategy(new IndefiniteWaitOneShotStartupCheckStrategy());
  }
}
