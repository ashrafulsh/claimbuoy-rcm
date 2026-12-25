package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.CodeSetStore.Listed;
import io.claimbuoy.billing.domain.CodeSet;
import java.util.List;
import java.util.function.Supplier;

public interface CodeCache {

  List<Listed> of(CodeSet set, String code, Supplier<List<Listed>> stored);
}
