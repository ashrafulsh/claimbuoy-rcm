package io.claimbuoy.fixture.application;

import org.springframework.transaction.annotation.Transactional;

@Transactional
public class UnauditedClassTransaction {

  public void change() {}
}
