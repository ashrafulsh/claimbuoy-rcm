package io.claimbuoy.testkit;

import com.github.dockerjava.api.command.InspectContainerResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.test.util.TestSocketUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

public enum LocalService {
  POSTGRES(postgres(), LocalService::postgresSettings),
  KAFKA(kafka(), LocalService::kafkaSettings),
  RABBIT(rabbit(), LocalService::rabbitSettings),
  REDIS(redis(), LocalService::redisSettings),
  SEARCH(search(), LocalService::searchSettings),
  IDENTITY(identity(), LocalService::identitySettings);

  private final GenericContainer<?> container;
  private final BiFunction<GenericContainer<?>, String, Map<String, String>> settings;

  LocalService(
      GenericContainer<?> container,
      BiFunction<GenericContainer<?>, String, Map<String, String>> settings) {
    this.container = container.withStartupAttempts(3);
    this.settings = settings;
  }

  GenericContainer<?> container() {
    return container;
  }

  Map<String, String> settingsFor(String application) {
    return settings.apply(container, application);
  }

  public void pause() {
    container.getDockerClient().pauseContainerCmd(container.getContainerId()).exec();
  }

  public void resume() {
    if (container.getCurrentContainerInfo().getState().getPaused()) {
      container.getDockerClient().unpauseContainerCmd(container.getContainerId()).exec();
    }
  }

  public static int edgePort() {
    return Ports.EDGE;
  }

  private static final class Ports {
    static final int EDGE = TestSocketUtils.findAvailableTcpPort();
  }

  private static final class Passwords {
    static final String BROKER = UUID.randomUUID().toString();
    static final String IDENTITY = UUID.randomUUID().toString();
    static final Map<String, String> DATABASE = databasePasswords();
  }

  private static Map<String, String> databasePasswords() {
    Map<String, String> passwords = new LinkedHashMap<>();
    for (String role : List.of("keycloak", "payersim_owner", "payersim_app")) {
      passwords.put("postgres_" + role, UUID.randomUUID().toString());
    }
    for (String database : List.of("billing", "edi", "ledger", "insight")) {
      for (String login : List.of("owner", "app", "relay", "support")) {
        passwords.put("postgres_" + database + "_" + login, UUID.randomUUID().toString());
      }
    }
    return passwords;
  }

  private static GenericContainer<?> postgres() {
    PostgreSQLContainer container =
        new PostgreSQLContainer(PinnedImages.named("POSTGRES", "postgres"))
            .withUsername("postgres")
            .withDatabaseName("postgres")
            .withPassword(UUID.randomUUID().toString())
            .withCopyFileToContainer(
                MountableFile.forHostPath(
                    PinnedImages.REPOSITORY.resolve("deploy/postgres/init.sh")),
                "/docker-entrypoint-initdb.d/init.sh");
    container.setCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300");
    Passwords.DATABASE.forEach(
        (name, password) ->
            container.withCopyToContainer(Transferable.of(password), "/run/secrets/" + name));
    return container;
  }

  private static Map<String, String> postgresSettings(
      GenericContainer<?> container, String application) {
    Map<String, String> settings = new LinkedHashMap<>(Passwords.DATABASE);
    settings.put("POSTGRES_ADDRESS", address(container, 5432));
    return settings;
  }

  private static GenericContainer<?> kafka() {
    KafkaContainer container =
        new KafkaContainer(PinnedImages.named("KAFKA", "apache/kafka"))
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
            .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m");
    container.setPortBindings(List.of("127.0.0.1::9092"));
    return container;
  }

  private static Map<String, String> kafkaSettings(
      GenericContainer<?> container, String application) {
    return Map.of(
        "KAFKA_ADDRESS",
        ((KafkaContainer) container).getBootstrapServers(),
        "kafka_" + application,
        "unused",
        "spring.kafka.properties.security.protocol",
        "PLAINTEXT");
  }

  private static final String EXCHANGES =
      """
      {"exchanges": [
        {"name": "cb.work", "vhost": "/", "type": "topic", "durable": true,
         "auto_delete": false, "internal": false, "arguments": {}},
        {"name": "cb.dead", "vhost": "/", "type": "topic", "durable": true,
         "auto_delete": false, "internal": false, "arguments": {}}]}
      """;

  private static final class Rabbit extends GenericContainer<Rabbit> {

    Rabbit() {
      super(PinnedImages.named("RABBITMQ", "rabbitmq"));
    }

    @Override
    protected void containerIsStarted(InspectContainerResponse started) {
      try {
        ExecResult made =
            execInContainer("rabbitmqctl", "import_definitions", "/tmp/exchanges.json");
        if (made.getExitCode() != 0) {
          throw new IllegalStateException(made.getStderr());
        }
      } catch (IOException failure) {
        throw new UncheckedIOException(failure);
      } catch (InterruptedException stopped) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static GenericContainer<?> rabbit() {
    GenericContainer<?> container =
        new Rabbit()
            .withCopyToContainer(Transferable.of(EXCHANGES), "/tmp/exchanges.json")
            .withCopyToContainer(
                Transferable.of(
                    "default_user = tests\ndefault_pass = %s\nloopback_users = none\n"
                        .formatted(Passwords.BROKER)),
                "/etc/rabbitmq/conf.d/30-login.conf")
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));
    container.setPortBindings(List.of("127.0.0.1::5672"));
    return container;
  }

  private static Map<String, String> rabbitSettings(
      GenericContainer<?> container, String application) {
    return Map.of(
        "RABBITMQ_ADDRESS",
        address(container, 5672),
        "rabbitmq_" + application,
        Passwords.BROKER,
        "spring.rabbitmq.username",
        "tests");
  }

  private static GenericContainer<?> redis() {
    GenericContainer<?> container =
        new GenericContainer<>(PinnedImages.named("REDIS", "redis"))
            .withCopyToContainer(
                Transferable.of("requirepass " + Passwords.BROKER + "\n"), "/redis.conf")
            .withCommand("redis-server", "/redis.conf")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
    container.setPortBindings(List.of("127.0.0.1::6379"));
    return container;
  }

  private static Map<String, String> redisSettings(
      GenericContainer<?> container, String application) {
    return Map.of(
        "REDIS_HOST",
        container.getHost(),
        "REDIS_PORT",
        String.valueOf(container.getMappedPort(6379)),
        "redis_" + application,
        Passwords.BROKER,
        "spring.data.redis.username",
        "default");
  }

  private static GenericContainer<?> search() {
    GenericContainer<?> container =
        new GenericContainer<>(PinnedImages.named("ELASTICSEARCH", "elasticsearch"))
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("xpack.ml.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            .waitingFor(
                Wait.forHttp("/_cluster/health")
                    .forPort(9200)
                    .withStartupTimeout(Duration.ofMinutes(3)));
    container.setPortBindings(List.of("127.0.0.1::9200"));
    return container;
  }

  private static Map<String, String> searchSettings(
      GenericContainer<?> container, String application) {
    return Map.of(
        "SEARCH_ADDRESS",
        "http://" + address(container, 9200),
        "elasticsearch_" + application,
        "unused");
  }

  private static GenericContainer<?> identity() {
    int port = TestSocketUtils.findAvailableTcpPort();
    GenericContainer<?> container =
        new GenericContainer<>(PinnedImages.named("KEYCLOAK", "keycloak/keycloak"))
            .withCopyFileToContainer(
                MountableFile.forHostPath(
                    PinnedImages.REPOSITORY.resolve("deploy/keycloak/claimbuoy-realm.json")),
                "/opt/keycloak/data/import/claimbuoy-realm.json")
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", Passwords.IDENTITY)
            .withEnv("KC_HOSTNAME", "http://localhost:" + port)
            .withEnv("KC_HOSTNAME_BACKCHANNEL_DYNAMIC", "true")
            .withEnv("EDGE_CLIENT_SECRET", Passwords.IDENTITY)
            .withEnv("BILLING_CLIENT_SECRET", Passwords.IDENTITY)
            .withEnv("LEDGER_CLIENT_SECRET", Passwords.IDENTITY)
            .withEnv("INSIGHT_CLIENT_SECRET", Passwords.IDENTITY)
            .withEnv("EDGE_ADDRESS", "http://localhost:" + edgePort())
            .withEnv("EDGE_INSIDE_ADDRESS", "http://host.docker.internal:" + edgePort())
            .withExtraHost("host.docker.internal", "host-gateway")
            .withCommand("start-dev", "--import-realm")
            .waitingFor(
                Wait.forHttp("/realms/claimbuoy")
                    .forPort(8080)
                    .withStartupTimeout(Duration.ofMinutes(3)));
    container.setPortBindings(List.of("127.0.0.1:" + port + ":8080"));
    container.addExposedPort(8080);
    return container;
  }

  private static Map<String, String> identitySettings(
      GenericContainer<?> container, String application) {
    String address = "http://localhost:" + container.getMappedPort(8080);
    return Map.of(
        "KEYCLOAK_ADDRESS",
        address,
        "KEYCLOAK_ISSUER",
        address + "/realms/claimbuoy",
        "EDGE_ADDRESS",
        "http://localhost:" + edgePort(),
        "keycloak_" + application + "_client",
        Passwords.IDENTITY);
  }

  static String identityPassword() {
    return Passwords.IDENTITY;
  }

  private static String address(GenericContainer<?> container, int port) {
    return container.getHost() + ":" + container.getMappedPort(port);
  }
}
