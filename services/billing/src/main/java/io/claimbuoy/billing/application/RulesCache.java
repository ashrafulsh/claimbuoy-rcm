package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.RuleSetStore.InUse;
import io.claimbuoy.billing.application.RuleSetStore.KeptRule;
import java.util.List;
import java.util.function.Supplier;

public interface RulesCache {

  List<KeptRule> of(InUse set, Supplier<List<KeptRule>> stored);
}
