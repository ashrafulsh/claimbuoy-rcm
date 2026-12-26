package io.claimbuoy.billing.application;

import java.util.UUID;

public interface RuleTester {

  void test(UUID testRun);
}
