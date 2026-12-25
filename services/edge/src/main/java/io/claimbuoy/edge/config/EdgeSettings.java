package io.claimbuoy.edge.config;

import java.net.URI;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("claimbuoy.edge")
public record EdgeSettings(
    URI address, Set<String> names, URI issuer, URI signIn, String secret, URI billing) {

  public static final String PROVIDER = "keycloak";
  public static final String CLIENT = "claimbuoy-edge";

  public String signInPath(String path) {
    return signIn + "/protocol/openid-connect/" + path;
  }
}
