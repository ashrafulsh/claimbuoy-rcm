package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import io.claimbuoy.edi.ExchangeUsingTheCodec;
import io.claimbuoy.fixture.adapter.in.web.ControllerReturningEntities;
import io.claimbuoy.fixture.adapter.in.web.ControllerReturningRecords;
import io.claimbuoy.fixture.adapter.in.web.ControllerWrappingAnEntity;
import io.claimbuoy.fixture.adapter.out.EncryptsByItself;
import io.claimbuoy.fixture.adapter.out.jpa.StoredClaim;
import io.claimbuoy.fixture.adapter.out.kafka.SendsThroughTheKafkaInterface;
import io.claimbuoy.fixture.adapter.out.kafka.SendsToKafka;
import io.claimbuoy.fixture.adapter.out.kafka.SendsWithItsOwnProducer;
import io.claimbuoy.fixture.adapter.out.rabbit.RefusesWithNack;
import io.claimbuoy.fixture.adapter.out.rabbit.SendsThroughTheRabbitInterface;
import io.claimbuoy.fixture.adapter.out.rabbit.SendsToRabbit;
import io.claimbuoy.fixture.application.ApplicationMakingItsOwnClock;
import io.claimbuoy.fixture.application.ApplicationReadingMilliseconds;
import io.claimbuoy.fixture.application.ApplicationReadingTheWallClock;
import io.claimbuoy.fixture.application.ApplicationUsingAdapter;
import io.claimbuoy.fixture.application.AuditedWrites;
import io.claimbuoy.fixture.application.NotAuditedWrites;
import io.claimbuoy.fixture.application.UnauditedClassTransaction;
import io.claimbuoy.fixture.application.UnauditedTemplate;
import io.claimbuoy.fixture.application.UnauditedTransaction;
import io.claimbuoy.fixture.config.ConfigurationMakingTheClock;
import io.claimbuoy.fixture.domain.CleanDomain;
import io.claimbuoy.fixture.domain.DomainCallingDoubleValue;
import io.claimbuoy.fixture.domain.DomainUsingSpring;
import io.claimbuoy.fixture.domain.DomainWithDoubleField;
import io.claimbuoy.fixture.domain.DomainWithFloatParameter;
import io.claimbuoy.fixture.other.LeavesAQueryOpen;
import io.claimbuoy.fixture.other.LeavesATemplateQueryOpen;
import io.claimbuoy.fixture.other.ReadsAWholeList;
import io.claimbuoy.fixture.other.UsesAnotherService;
import io.claimbuoy.fixture.other.UsesTheCodec;
import io.claimbuoy.fixture.other.UsesThePlatform;
import io.claimbuoy.neighbour.NeighbourType;
import io.claimbuoy.payersim.SimulatorUsingThePlatform;
import io.claimbuoy.platform.PlatformType;
import io.claimbuoy.x12.CodecType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ArchitectureRulesTest {

  @Test
  void domainMayNotUseAFramework() {
    assertViolated(ArchitectureRules.domainUsesOnlyJava(), DomainUsingSpring.class);
    assertHeld(ArchitectureRules.domainUsesOnlyJava(), CleanDomain.class);
  }

  @Test
  void innerLayersMayNotUseAnAdapter() {
    assertViolated(
        ArchitectureRules.innerLayersIgnoreAdapters(),
        ApplicationUsingAdapter.class,
        StoredClaim.class);
  }

  @ParameterizedTest
  @ValueSource(
      classes = {
        DomainWithDoubleField.class,
        DomainWithFloatParameter.class,
        DomainCallingDoubleValue.class
      })
  void domainMayNotUseFloatingPoint(Class<?> offender) {
    assertViolated(ArchitectureRules.domainHasNoFloatingPoint(), offender);
    assertHeld(ArchitectureRules.domainHasNoFloatingPoint(), CleanDomain.class);
  }

  @Test
  void serviceMayNotUseAnotherService() {
    assertViolated(
        ArchitectureRules.servicesIgnoreEachOther(), UsesAnotherService.class, NeighbourType.class);
    assertHeld(
        ArchitectureRules.servicesIgnoreEachOther(), UsesThePlatform.class, PlatformType.class);
  }

  @Test
  void simulatorMayNotShareALibrary() {
    assertViolated(
        ArchitectureRules.simulatorSharesNoLibrary(),
        SimulatorUsingThePlatform.class,
        PlatformType.class);
  }

  @Test
  void onlyThePartnerExchangeUsesTheCodec() {
    assertViolated(
        ArchitectureRules.onlyThePartnerExchangeUsesTheCodec(),
        UsesTheCodec.class,
        CodecType.class);
    assertHeld(
        ArchitectureRules.onlyThePartnerExchangeUsesTheCodec(),
        ExchangeUsingTheCodec.class,
        CodecType.class);
  }

  @ParameterizedTest
  @ValueSource(
      classes = {
        SendsToKafka.class,
        SendsWithItsOwnProducer.class,
        SendsThroughTheKafkaInterface.class,
        SendsToRabbit.class,
        SendsThroughTheRabbitInterface.class,
        EncryptsByItself.class
      })
  void onlyThePlatformSendsAndEncrypts(Class<?> offender) {
    assertViolated(ArchitectureRules.onlyThePlatformSendsAndEncrypts(), offender);
  }

  @Test
  void refusalWithNackIsForbidden() {
    assertViolated(ArchitectureRules.nobodyRefusesWithNack(), RefusesWithNack.class);
  }

  @ParameterizedTest
  @ValueSource(classes = {ControllerReturningEntities.class, ControllerWrappingAnEntity.class})
  void controllerMayNotTouchAnEntity(Class<?> offender) {
    assertViolated(ArchitectureRules.controllersTouchNoEntity(), offender, StoredClaim.class);
    assertHeld(ArchitectureRules.controllersTouchNoEntity(), ControllerReturningRecords.class);
  }

  @ParameterizedTest
  @ValueSource(
      classes = {
        ApplicationReadingTheWallClock.class,
        ApplicationReadingMilliseconds.class,
        ApplicationMakingItsOwnClock.class
      })
  void timeComesFromTheInjectedClock(Class<?> offender) {
    assertViolated(ArchitectureRules.timeComesFromTheInjectedClock(), offender);
    assertHeld(
        ArchitectureRules.timeComesFromTheInjectedClock(),
        CleanDomain.class,
        ConfigurationMakingTheClock.class);
  }

  @ParameterizedTest
  @ValueSource(
      classes = {
        UnauditedTransaction.class,
        UnauditedClassTransaction.class,
        UnauditedTemplate.class
      })
  void everyUseCaseThatWritesIsAudited(Class<?> offender) {
    assertViolated(ArchitectureRules.everyWriteIsAudited(), offender);
    assertHeld(
        ArchitectureRules.everyWriteIsAudited(), AuditedWrites.class, NotAuditedWrites.class);
  }

  @ParameterizedTest
  @ValueSource(classes = {LeavesAQueryOpen.class, LeavesATemplateQueryOpen.class})
  void aQueryGivesItsConnectionBack(Class<?> offender) {
    assertViolated(ArchitectureRules.queriesGiveTheirConnectionBack(), offender);
    assertHeld(ArchitectureRules.queriesGiveTheirConnectionBack(), ReadsAWholeList.class);
  }

  private static void assertViolated(ArchRule rule, Class<?>... classes) {
    assertThat(violated(rule, classes)).as(rule.getDescription()).isTrue();
  }

  private static void assertHeld(ArchRule rule, Class<?>... classes) {
    assertThat(violated(rule, classes)).as(rule.getDescription()).isFalse();
  }

  private static boolean violated(ArchRule rule, Class<?>... classes) {
    return rule.evaluate(new ClassFileImporter().importClasses(classes)).hasViolation();
  }
}
