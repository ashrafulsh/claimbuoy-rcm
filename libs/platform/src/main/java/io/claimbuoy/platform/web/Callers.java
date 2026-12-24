package io.claimbuoy.platform.web;

import static java.util.stream.Collectors.toSet;

import io.claimbuoy.platform.tenancy.TenantScope;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.ErrorResponseException;

final class Callers {

  static final String TENANT_HEADER = "X-CB-Tenant";

  private static final String CLIENTS = "claimbuoy-";
  private static final Duration FRESH = Duration.ofMinutes(10);

  private final String service;
  private final Permissions permissions;
  private final ObjectProvider<GrantsSource> grants;
  private final MeterRegistry metrics;
  private final Clock clock;

  Callers(
      String service,
      Permissions permissions,
      ObjectProvider<GrantsSource> grants,
      MeterRegistry metrics,
      Clock clock) {
    this.service = service;
    this.permissions = permissions;
    this.grants = grants;
    this.metrics = metrics;
    this.clock = clock;
  }

  Caller admit(Operation operation, String tenantHeader) {
    Jwt token = token();
    if (operation.isInternal()) {
      return service(operation, token, tenantHeader);
    }
    if (tenantHeader != null) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST,
          "tenant-header-refused",
          "The tenant comes from the sign-in, not from a header.");
    }
    Caller caller = person(token);
    if (!operation.isForEverybody()) {
      require(operation, caller, token);
    }
    return caller;
  }

  private Caller person(Jwt token) {
    UUID subject = uuid(token.getSubject());
    List<String> claimed = token.getClaimAsStringList("roles");
    Set<String> signedInWith = claimed == null ? Set.of() : Set.copyOf(claimed);
    String tenant = token.getClaimAsString("tenant_id");
    if (tenant == null) {
      if (!signedInWith.contains(Permissions.PLATFORM_ADMIN)) {
        throw noAccess();
      }
      return caller(TenantScope.system(subject), token, Set.of(Permissions.PLATFORM_ADMIN));
    }
    GrantsSource source = grants.getIfAvailable();
    if (source == null) {
      return caller(new TenantScope(uuid(tenant), subject, false, Set.of()), token, Set.of());
    }
    Grants granted = source.of(uuid(tenant), subject).orElseThrow(Callers::noAccess);
    Set<String> roles = new HashSet<>(granted.roles());
    roles.retainAll(signedInWith);
    roles.remove(Permissions.PLATFORM_ADMIN);
    return caller(
        new TenantScope(uuid(tenant), granted.user(), granted.allPractices(), granted.practices()),
        token,
        roles);
  }

  private Caller caller(TenantScope scope, Jwt token, Set<String> roles) {
    String name = token.getClaimAsString("name");
    return new Caller(scope, name == null ? "" : name, roles, permissions.of(roles));
  }

  private void require(Operation operation, Caller caller, Jwt token) {
    String needed = operation.permission();
    if (!caller.permissions().contains(needed)) {
      metrics.counter("cb.authz.denied", "service", service, "permission", needed).increment();
      throw caller.isPlatform()
          ? Problems.notFound()
          : Problems.refusal(
              HttpStatus.FORBIDDEN, "access-denied", "Your roles do not allow this.");
    }
    if (operation.isApproval() && !isFresh(token.getClaimAsInstant("auth_time"))) {
      throw Problems.refusal(
          HttpStatus.UNAUTHORIZED,
          "step-up-required",
          "An approval needs a sign-in of the last 10 minutes. Sign in again.");
    }
  }

  private boolean isFresh(Instant signedIn) {
    return signedIn != null && signedIn.isAfter(clock.instant().minus(FRESH));
  }

  private Caller service(Operation operation, Jwt token, String tenantHeader) {
    String client = token.getClaimAsString("azp");
    Set<String> allowed = operation.callers().stream().map(CLIENTS::concat).collect(toSet());
    if (client == null || !allowed.contains(client)) {
      metrics
          .counter("cb.authz.denied", "service", service, "permission", operation.id())
          .increment();
      throw Problems.refusal(
          HttpStatus.FORBIDDEN, "access-denied", "This call is not open to the caller.");
    }
    UUID tenant;
    try {
      tenant = UUID.fromString(tenantHeader == null ? "" : tenantHeader);
    } catch (IllegalArgumentException wrong) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "tenant-missing", "Send the tenant in the header X-CB-Tenant.");
    }
    return new Caller(TenantScope.wholeTenant(tenant), client, Set.of(), Set.of());
  }

  private static Jwt token() {
    if (SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken signedIn) {
      return signedIn.getToken();
    }
    throw signInFirst();
  }

  private static UUID uuid(String claim) {
    try {
      return UUID.fromString(claim);
    } catch (IllegalArgumentException | NullPointerException wrong) {
      throw signInFirst();
    }
  }

  private static ErrorResponseException signInFirst() {
    return Problems.refusal(HttpStatus.UNAUTHORIZED, "sign-in-required", "Sign in first.");
  }

  private static ErrorResponseException noAccess() {
    return Problems.refusal(
        HttpStatus.FORBIDDEN, "no-access", "This account is not open in ClaimBuoy.");
  }
}
