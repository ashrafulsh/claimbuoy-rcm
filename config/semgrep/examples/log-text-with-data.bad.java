class Bad {

  private static final Logger LOG = LoggerFactory.getLogger(Bad.class);

  void badJoinedText(Patient patient) {
    LOG.info("saved " + patient.name());
  }

  void badVariable(String text) {
    LOG.warn(text);
  }

  void badFormatted(Patient patient) {
    LOG.atWarn().addKeyValue("queue", "work").log("saved %s".formatted(patient.name()));
  }

  void badBuilderWithVariable(String text, Exception cause) {
    LOG.atError().setCause(cause).log(text);
  }

  void badMessageOfAnError(Exception failure) {
    LOG.error(failure.getMessage(), failure);
  }
}
