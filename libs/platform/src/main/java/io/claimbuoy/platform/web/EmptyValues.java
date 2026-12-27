package io.claimbuoy.platform.web;

import java.beans.PropertyEditorSupport;
import java.util.UUID;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

@ControllerAdvice
class EmptyValues {

  @InitBinder
  void refuse(WebDataBinder binder) {
    binder.registerCustomEditor(
        UUID.class,
        new PropertyEditorSupport() {
          @Override
          public void setAsText(String text) {
            setValue(UUID.fromString(text));
          }
        });
    binder.registerCustomEditor(
        Enum.class,
        new PropertyEditorSupport() {
          @Override
          public void setAsText(String text) {
            if (text.isBlank()) {
              throw new IllegalArgumentException("an empty name");
            }
            setValue(text);
          }
        });
  }
}
