package io.claimbuoy.platform;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

public final class Contracts {

  private Contracts() {}

  public static boolean exists(String name) {
    return Contracts.class.getResource(path(name)) != null;
  }

  @SuppressWarnings("unchecked")
  public static <T> T read(String name) {
    try (InputStream file = Contracts.class.getResourceAsStream(path(name))) {
      if (file == null) {
        throw new IllegalArgumentException("there is no contract " + name);
      }
      return (T) new Yaml(new SafeConstructor(new LoaderOptions())).load(file);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }

  private static String path(String name) {
    return "/contracts/" + name;
  }
}
