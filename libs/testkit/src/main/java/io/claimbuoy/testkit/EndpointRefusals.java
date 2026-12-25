package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.platform.web.Operation;
import io.claimbuoy.platform.web.Operations;
import io.claimbuoy.platform.web.Permissions;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public abstract class EndpointRefusals {

  protected static final SignedTokens TOKENS = SignedTokens.LOCAL;

  private static final UUID ANY_TENANT = UUID.randomUUID();
  private static final Permissions PERMISSIONS = Permissions.load();
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final List<Integer> REFUSED = List.of(401, 403);

  @LocalServerPort private int port;
  @Autowired private Operations operations;
  @Autowired private RequestMappingHandlerMapping requestMappingHandlerMapping;
  @Autowired private FilterChainProxy filters;

  protected UUID tenant() {
    return ANY_TENANT;
  }

  protected String tokenOf(String role) {
    return TOKENS.person(ANY_TENANT, UUID.randomUUID(), role);
  }

  @Test
  void everyAddressOfTheServiceIsInTheContract() {
    List<String> served =
        requestMappingHandlerMapping.getHandlerMethods().values().stream()
            .filter(handler -> handler.getBeanType().getName().startsWith("io.claimbuoy."))
            .map(handler -> handler.getMethod().getName())
            .toList();

    assertThat(served)
        .containsExactlyInAnyOrderElementsOf(operations.all().stream().map(Operation::id).toList());
  }

  @TestFactory
  Stream<DynamicTest> aCallWithoutAValidTokenIsRefused() {
    Map<String, Object> claims =
        Map.of("roles", List.of("TENANT_ADMIN"), "tenant_id", tenant().toString());
    Map<String, String> tokens =
        Map.of(
            "text",
            "nonsense",
            "unsigned",
            TOKENS.unsigned(claims),
            "stranger's key",
            TOKENS.signedByAStranger(claims),
            "another realm",
            TOKENS.token(Map.of("iss", "http://127.0.0.1/realms/other")),
            "ended",
            TOKENS.token(Map.of("exp", 1_700_000_000L)));
    return operations.all().stream()
        .flatMap(
            operation ->
                Stream.concat(
                    Stream.of(refusal(operation, "no token", null, 401, "sign-in-required")),
                    tokens.entrySet().stream()
                        .map(
                            token ->
                                refusal(
                                    operation,
                                    token.getKey(),
                                    token.getValue(),
                                    401,
                                    "sign-in-required"))));
  }

  @Test
  void writesWithoutAnAccessTokenMeetTheProtectionAgainstForgery() {
    assertThat(filters.getFilters("/api/")).hasAtLeastOneElementOfType(CsrfFilter.class);
  }

  @TestFactory
  Stream<DynamicTest> whatABrowserSendsByItselfNeverSignsIn() {
    String token = tokenOf("TENANT_ADMIN");
    Map<String, String> sentByItself =
        Map.of(
            "Cookie",
            "access_token=" + token + "; SESSION=" + token + "; JSESSIONID=" + token,
            "Authorization",
            "Basic "
                + Base64.getEncoder()
                    .encodeToString(("admin:" + token).getBytes(StandardCharsets.UTF_8)));
    return operations.all().stream()
        .map(
            operation ->
                DynamicTest.dynamicTest(
                    operation.id(),
                    () -> {
                      HttpResponse<String> answer = call(operation, null, sentByItself);
                      assertRefused(answer, 401, "sign-in-required");
                      assertThat(answer.headers().allValues("Set-Cookie")).isEmpty();
                    }));
  }

  @TestFactory
  Stream<DynamicTest> aRoleWithoutThePermissionIsRefused() {
    return publicOperations()
        .flatMap(
            operation ->
                PERMISSIONS.roles().stream()
                    .filter(role -> !allows(operation, role))
                    .map(
                        role ->
                            role.equals(Permissions.PLATFORM_ADMIN)
                                ? refusal(operation, role, TOKENS.platformAdmin(), 404, "not-found")
                                : refusal(operation, role, tokenOf(role), 403, "access-denied")));
  }

  @TestFactory
  Stream<DynamicTest> aRoleWithThePermissionComesThrough() {
    return publicOperations()
        .flatMap(
            operation ->
                PERMISSIONS.roles().stream()
                    .filter(role -> allows(operation, role))
                    .map(
                        role ->
                            DynamicTest.dynamicTest(
                                operation.id() + " as " + role,
                                () ->
                                    assertThat(
                                            call(
                                                    operation,
                                                    role.equals(Permissions.PLATFORM_ADMIN)
                                                        ? TOKENS.platformAdmin()
                                                        : tokenOf(role),
                                                    Map.of())
                                                .statusCode())
                                        .isNotIn(REFUSED)
                                        .isLessThan(500))));
  }

  @TestFactory
  Stream<DynamicTest> aServiceTokenIsRefusedOnThePublicAddresses() {
    return publicOperations()
        .map(
            operation ->
                refusal(operation, "service", TOKENS.service("ledger"), 403, "access-denied"));
  }

  @TestFactory
  Stream<DynamicTest> aTenantHeaderIsRefusedOnThePublicAddresses() {
    Map<String, String> header = Map.of("X-CB-Tenant", UUID.randomUUID().toString());
    return publicOperations()
        .map(
            operation ->
                DynamicTest.dynamicTest(
                    operation.id(),
                    () ->
                        assertRefused(
                            call(operation, tokenOf("TENANT_ADMIN"), header),
                            400,
                            "tenant-header-refused")));
  }

  @TestFactory
  Stream<DynamicTest> anInternalAddressIsOpenToTheNamedServicesOnly() {
    return operations.all().stream()
        .filter(Operation::isInternal)
        .flatMap(
            operation ->
                Stream.of(
                    refusal(operation, "a person", tokenOf("TENANT_ADMIN"), 403, "access-denied"),
                    refusal(
                        operation, "a stranger", TOKENS.service("payersim"), 403, "access-denied"),
                    refusal(
                        operation,
                        "no tenant",
                        TOKENS.service(operation.callers().getFirst()),
                        400,
                        "tenant-missing")));
  }

  private Stream<Operation> publicOperations() {
    return operations.all().stream().filter(operation -> !operation.isInternal());
  }

  private static boolean allows(Operation operation, String role) {
    return operation.isForEverybody()
        || PERMISSIONS.of(List.of(role)).contains(operation.permission());
  }

  private DynamicTest refusal(
      Operation operation, String who, String token, int status, String code) {
    return DynamicTest.dynamicTest(
        operation.id() + " as " + who,
        () -> assertRefused(call(operation, token, Map.of()), status, code));
  }

  private static void assertRefused(HttpResponse<String> answer, int status, String code) {
    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(status);
    assertThat(answer.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    JsonNode problem = JsonMapper.shared().readTree(answer.body());
    assertThat(problem.path("type").asString()).isEqualTo("urn:claimbuoy:problem:" + code);
  }

  private String contentTypeOf(Operation operation) {
    return requestMappingHandlerMapping.getHandlerMethods().entrySet().stream()
        .filter(served -> served.getValue().getMethod().getName().equals(operation.id()))
        .flatMap(
            served -> served.getKey().getConsumesCondition().getConsumableMediaTypes().stream())
        .map(MediaType::toString)
        .findFirst()
        .orElse(MediaType.APPLICATION_JSON_VALUE);
  }

  private HttpResponse<String> call(Operation operation, String token, Map<String, String> headers)
      throws IOException, InterruptedException {
    String path = operation.path().replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Content-Type", contentTypeOf(operation))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .method(
                operation.method(),
                operation.method().equals("GET")
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString("{}"));
    headers.forEach(request::header);
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
