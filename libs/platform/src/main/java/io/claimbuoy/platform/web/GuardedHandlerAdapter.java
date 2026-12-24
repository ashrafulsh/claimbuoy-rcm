package io.claimbuoy.platform.web;

import io.claimbuoy.platform.tenancy.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

final class GuardedHandlerAdapter extends RequestMappingHandlerAdapter {

  private static final String OUR_CODE = "io.claimbuoy.";

  private final Operations operations;
  private final Callers callers;
  private final ObjectProvider<IdempotentCalls> calls;

  GuardedHandlerAdapter(
      Operations operations, Callers callers, ObjectProvider<IdempotentCalls> calls) {
    this.operations = operations;
    this.callers = callers;
    this.calls = calls;
  }

  @Override
  protected ModelAndView handleInternal(
      HttpServletRequest request, HttpServletResponse response, HandlerMethod handler)
      throws Exception {
    if (!handler.getBeanType().getName().startsWith(OUR_CODE)) {
      return super.handleInternal(request, response, handler);
    }
    Operation operation = operations.named(handler.getMethod().getName());
    Caller caller = callers.admit(operation, request.getHeader(Callers.TENANT_HEADER));
    caller.remember();
    return TenantContext.<ModelAndView, Exception>call(
        caller.scope(),
        () ->
            operation.once()
                ? calls
                    .getObject()
                    .handle(
                        request,
                        response,
                        (again, answer) -> super.handleInternal(again, answer, handler))
                : super.handleInternal(request, response, handler));
  }
}
