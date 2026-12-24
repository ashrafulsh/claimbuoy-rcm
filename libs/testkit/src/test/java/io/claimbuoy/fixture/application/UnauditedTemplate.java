package io.claimbuoy.fixture.application;

import org.springframework.transaction.support.TransactionTemplate;

public class UnauditedTemplate {

  private final TransactionTemplate transaction;

  UnauditedTemplate(TransactionTemplate transaction) {
    this.transaction = transaction;
  }

  public void change() {
    transaction.executeWithoutResult(status -> {});
  }
}
