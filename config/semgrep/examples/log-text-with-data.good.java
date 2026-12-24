class Good {

  private static final Logger LOG = LoggerFactory.getLogger(Good.class);

  void goodText() {
    LOG.info("saved");
  }

  void goodCause(Exception cause) {
    LOG.warn("the database cannot be reached", cause);
  }

  void goodFields(UUID id, Exception cause) {
    LOG.atWarn().setCause(cause).addKeyValue("subject", id).log("a person was not saved");
  }

  void goodNumber(int rows) {
    LOG.atInfo().log("{} rows wait", rows);
  }
}
