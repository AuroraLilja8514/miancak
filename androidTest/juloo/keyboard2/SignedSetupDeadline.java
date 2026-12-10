package juloo.keyboard2;

/** Monotonic limits for observing the actual setup UI. */
final class SignedSetupDeadline
{
  static final long TOTAL_MS = 1260000; // App transfer deadline + six minutes for activation.
  static final long START_MS = 45000;
  private final long start;
  private boolean started;

  SignedSetupDeadline(long start) { this.start = start; }

  int advance(long now, String stage)
  {
    if (stage != null && stage.startsWith("terminal-"))
      throw new AssertionError("WANXIANG_SETUP_" + stage);
    if (now - start >= TOTAL_MS)
      throw new AssertionError("WANXIANG_SETUP_READY_DEADLINE");
    if ("ready".equals(stage)) return 100;
    if (stage != null) started = true;
    if (!started && now - start >= START_MS)
      throw new AssertionError("WANXIANG_SETUP_DID_NOT_START");
    // The app already limits connect/read stalls and the whole transfer.
    // A fixed percentage-idle timeout could interrupt grammar extraction at 93%.
    return -1;
  }
}
