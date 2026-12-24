package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.toSet;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.common.acl.AccessControlEntry;
import org.apache.kafka.common.acl.AclBinding;
import org.apache.kafka.common.acl.AclBindingFilter;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.acl.AclPermissionType;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePattern;
import org.apache.kafka.common.resource.ResourceType;

final class Rights {

  private Rights() {}

  public static void main(String[] args) throws Exception {
    Set<AclBinding> wanted =
        new BufferedReader(new InputStreamReader(System.in))
            .lines()
            .flatMap(Rights::bindings)
            .collect(toSet());
    try (Admin admin =
        Admin.create(
            Map.of(
                "bootstrap.servers",
                "kafka:9092",
                "security.protocol",
                "SASL_PLAINTEXT",
                "sasl.mechanism",
                "PLAIN",
                "sasl.jaas.config",
                "org.apache.kafka.common.security.plain.PlainLoginModule required username=\"admin\" password=\""
                    + System.getenv("KAFKA_ADMIN")
                    + "\";"))) {
      Set<AclBinding> there =
          new HashSet<>(admin.describeAcls(AclBindingFilter.ANY).values().get());
      Set<AclBinding> old = new HashSet<>(there);
      old.removeAll(wanted);
      wanted.removeAll(there);
      admin.createAcls(wanted).all().get();
      admin.deleteAcls(old.stream().map(AclBinding::toFilter).toList()).all().get();
      System.out.println("kafka rights: " + wanted.size() + " new, " + old.size() + " taken away");
    }
  }

  private static Stream<AclBinding> bindings(String line) {
    String[] right = line.split(" ");
    var things =
        new ResourcePattern(
            ResourceType.valueOf(right[1]), right[3], PatternType.valueOf(right[2]));
    return Stream.of(right[4].split(","))
        .map(
            operation ->
                new AclBinding(
                    things,
                    new AccessControlEntry(
                        "User:" + right[0],
                        "*",
                        AclOperation.valueOf(operation),
                        AclPermissionType.ALLOW)));
  }
}
