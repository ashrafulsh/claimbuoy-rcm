package io.claimbuoy.fixture.application;

import org.springframework.transaction.annotation.Transactional;

public class UnauditedTransaction {

  @Transactional
  public void change() {}
}
