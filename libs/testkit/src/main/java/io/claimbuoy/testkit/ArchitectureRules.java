package io.claimbuoy.testkit;

import static com.tngtech.archunit.base.DescribedPredicate.anyElementThat;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noCodeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.properties.HasAnnotations;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class ArchitectureRules {

  private static final String DOMAIN = "io.claimbuoy.*.domain..";
  private static final String APPLICATION = "io.claimbuoy.*.application..";
  private static final String ADAPTER = "io.claimbuoy.*.adapter..";
  private static final String ENTRANCE = "io.claimbuoy.*.adapter.in..";
  private static final String CONFIG = "io.claimbuoy.*.config..";
  private static final String PLATFORM = "io.claimbuoy.platform..";
  private static final String X12 = "io.claimbuoy.x12..";
  private static final String EXCHANGE = "io.claimbuoy.edi..";
  private static final String SIMULATOR = "io.claimbuoy.payersim..";
  private static final String CLOCK = "java.time.Clock";
  private static final String AUDITED = "io.claimbuoy.platform.audit.Audited";
  private static final String NOT_AUDITED = "io.claimbuoy.platform.audit.NotAudited";
  private static final String TRANSACTIONAL =
      "org.springframework.transaction.annotation.Transactional";
  private static final String TRANSACTIONS =
      "org.springframework.transaction.support.TransactionOperations";
  private static final Set<String> FLOATING_POINT_NAMES =
      Set.of("double", "float", "java.lang.Double", "java.lang.Float");
  private static final Set<String> GUARDED_TOOLS =
      Set.of(
          "org.apache.kafka.clients.producer.KafkaProducer",
          "org.apache.kafka.clients.producer.Producer",
          "org.springframework.kafka.core.KafkaOperations",
          "org.springframework.kafka.core.KafkaTemplate",
          "org.springframework.amqp.core.AmqpTemplate",
          "org.springframework.amqp.rabbit.core.RabbitOperations",
          "org.springframework.amqp.rabbit.core.RabbitTemplate",
          "javax.crypto.Cipher");

  private static final DescribedPredicate<JavaClass> FLOATING_POINT_TYPE =
      DescribedPredicate.describe(
          "a floating point type",
          type -> FLOATING_POINT_NAMES.contains(type.getBaseComponentType().getName()));
  private static final DescribedPredicate<JavaClass> GUARDED_TOOL =
      DescribedPredicate.describe(
          "send to a broker or encrypt", type -> GUARDED_TOOLS.contains(type.getName()));
  private static final DescribedPredicate<JavaAccess<?>> USES_FLOATING_POINT =
      DescribedPredicate.describe(
          "target takes or returns a floating point value",
          access ->
              access.getTarget() instanceof CodeUnitAccessTarget target
                  && (FLOATING_POINT_TYPE.test(target.getRawReturnType())
                      || target.getRawParameterTypes().stream().anyMatch(FLOATING_POINT_TYPE)));
  private static final DescribedPredicate<JavaAccess<?>> REFUSES_WITH_NACK =
      DescribedPredicate.describe(
          "target is basicNack", access -> access.getTarget().getName().equals("basicNack"));
  private static final DescribedPredicate<JavaAccess<?>> READS_THE_WALL_CLOCK =
      DescribedPredicate.describe(
          "target reads the time without an injected clock",
          access ->
              access.getTarget() instanceof CodeUnitAccessTarget target
                  && readsTheWallClock(target));

  private static final ArchCondition<JavaClass> HAVE_AN_ENTRY_FOR_EACH_WRITE =
      new ArchCondition<>("say @Audited or @NotAudited where they write") {
        @Override
        public void check(JavaClass type, ConditionEvents events) {
          boolean isAudited =
              type.getMethods().stream().anyMatch(method -> method.isAnnotatedWith(AUDITED));
          boolean opensTransactions =
              type.getMethodCallsFromSelf().stream()
                  .anyMatch(
                      call ->
                          call.getTargetOwner().isAssignableTo(TRANSACTIONS)
                              && call.getName().startsWith("execute"));
          if (writes(type) || opensTransactions && !isAudited) {
            events.add(SimpleConditionEvent.violated(type, type.getName() + " has no entry"));
          }
          type.getMethods().stream()
              .filter(ArchitectureRules::writes)
              .filter(
                  method ->
                      !method.isAnnotatedWith(AUDITED) && !method.isAnnotatedWith(NOT_AUDITED))
              .forEach(
                  method ->
                      events.add(
                          SimpleConditionEvent.violated(
                              method, method.getFullName() + " has no entry")));
        }
      };

  private static final DescribedPredicate<JavaAccess<?>> LEAVES_A_QUERY_OPEN =
      DescribedPredicate.describe(
          "target is a stream over a query, which keeps its connection until it is closed",
          access ->
              access.getTarget().getName().equals("queryForStream")
                  || access
                      .getTarget()
                      .getFullName()
                      .equals(
                          "org.springframework.jdbc.core.simple.JdbcClient$MappedQuerySpec.stream()"));

  private ArchitectureRules() {}

  public static List<ArchRule> all() {
    return List.of(
        domainUsesOnlyJava(),
        innerLayersIgnoreAdapters(),
        domainHasNoFloatingPoint(),
        servicesIgnoreEachOther(),
        simulatorSharesNoLibrary(),
        onlyThePartnerExchangeUsesTheCodec(),
        onlyThePlatformSendsAndEncrypts(),
        nobodyRefusesWithNack(),
        controllersTouchNoEntity(),
        timeComesFromTheInjectedClock(),
        everyWriteIsAudited(),
        queriesGiveTheirConnectionBack());
  }

  public static ArchRule domainUsesOnlyJava() {
    return classes()
        .that()
        .resideInAPackage(DOMAIN)
        .should()
        .onlyDependOnClassesThat(resideInAnyPackage("java..", DOMAIN))
        .allowEmptyShould(true);
  }

  public static ArchRule innerLayersIgnoreAdapters() {
    return noClasses()
        .that()
        .resideInAnyPackage(DOMAIN, APPLICATION)
        .should()
        .dependOnClassesThat()
        .resideInAPackage(ADAPTER)
        .allowEmptyShould(true);
  }

  public static ArchRule domainHasNoFloatingPoint() {
    ArchRule fields =
        noFields()
            .that()
            .areDeclaredInClassesThat()
            .resideInAPackage(DOMAIN)
            .should()
            .haveRawType(FLOATING_POINT_TYPE)
            .allowEmptyShould(true);
    ArchRule signatures =
        noCodeUnits()
            .that()
            .areDeclaredInClassesThat()
            .resideInAPackage(DOMAIN)
            .should()
            .haveRawReturnType(FLOATING_POINT_TYPE)
            .orShould()
            .haveRawParameterTypes(anyElementThat(FLOATING_POINT_TYPE))
            .allowEmptyShould(true);
    ArchRule calls =
        noClasses()
            .that()
            .resideInAPackage(DOMAIN)
            .should()
            .accessTargetWhere(USES_FLOATING_POINT)
            .allowEmptyShould(true);
    return CompositeArchRule.of(fields).and(signatures).and(calls);
  }

  public static ArchRule servicesIgnoreEachOther() {
    return slices()
        .matching("io.claimbuoy.(*)..")
        .namingSlices("$1")
        .should()
        .notDependOnEachOther()
        .ignoreDependency(DescribedPredicate.alwaysTrue(), resideInAnyPackage(PLATFORM, X12))
        .allowEmptyShould(true);
  }

  public static ArchRule simulatorSharesNoLibrary() {
    return noClasses()
        .that()
        .resideInAPackage(SIMULATOR)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(PLATFORM, X12)
        .allowEmptyShould(true);
  }

  public static ArchRule onlyThePartnerExchangeUsesTheCodec() {
    return noClasses()
        .that()
        .resideOutsideOfPackages(X12, EXCHANGE)
        .should()
        .dependOnClassesThat()
        .resideInAPackage(X12)
        .allowEmptyShould(true);
  }

  public static ArchRule onlyThePlatformSendsAndEncrypts() {
    return noClasses()
        .that()
        .resideOutsideOfPackage(PLATFORM)
        .should()
        .dependOnClassesThat(GUARDED_TOOL)
        .allowEmptyShould(true);
  }

  public static ArchRule nobodyRefusesWithNack() {
    return noClasses().should().accessTargetWhere(REFUSES_WITH_NACK).allowEmptyShould(true);
  }

  public static ArchRule controllersTouchNoEntity() {
    return noClasses()
        .that()
        .resideInAPackage(ENTRANCE)
        .or()
        .areMetaAnnotatedWith("org.springframework.stereotype.Controller")
        .should()
        .dependOnClassesThat()
        .areAnnotatedWith("jakarta.persistence.Entity")
        .allowEmptyShould(true);
  }

  public static ArchRule timeComesFromTheInjectedClock() {
    return noClasses()
        .that(DescribedPredicate.not(resideInAPackage(CONFIG)))
        .should()
        .accessTargetWhere(READS_THE_WALL_CLOCK)
        .allowEmptyShould(true);
  }

  public static ArchRule everyWriteIsAudited() {
    return classes()
        .that()
        .resideInAPackage(APPLICATION)
        .and()
        .resideOutsideOfPackage(SIMULATOR)
        .and()
        .areNotAnnotatedWith(NOT_AUDITED)
        .should(HAVE_AN_ENTRY_FOR_EACH_WRITE)
        .allowEmptyShould(true);
  }

  private static boolean writes(HasAnnotations<?> place) {
    return place
        .tryGetAnnotationOfType(TRANSACTIONAL)
        .filter(annotation -> !annotation.get("readOnly").equals(Optional.of(true)))
        .isPresent();
  }

  public static ArchRule queriesGiveTheirConnectionBack() {
    return noClasses().should().accessTargetWhere(LEAVES_A_QUERY_OPEN).allowEmptyShould(true);
  }

  private static boolean readsTheWallClock(CodeUnitAccessTarget target) {
    String owner = target.getOwner().getName();
    boolean takesAClock =
        target.getRawParameterTypes().stream().anyMatch(type -> type.getName().equals(CLOCK));
    return switch (target.getName()) {
      case "now" -> owner.startsWith("java.time.") && !takesAClock;
      case "currentTimeMillis" -> owner.equals("java.lang.System");
      case "<init>" -> owner.equals("java.util.Date") && target.getRawParameterTypes().isEmpty();
      default -> owner.equals(CLOCK) && target.getName().startsWith("system");
    };
  }
}
