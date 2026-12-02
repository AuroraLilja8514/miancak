package juloo.keyboard2;
public final class TestEvidence
{
  public static java.io.File directory(android.content.Context context)
  {
    java.io.File dir = new java.io.File(context.getFilesDir(), "test-results");
    if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("Cannot save test evidence");
    return dir;
  }
  static void optional(ProgressEvidence.Cleanup capture)
  {
    try { capture.run(); }
    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    catch (Exception | AssertionError unavailable)
    { android.util.Log.w("MiancakTestEvidence", "optional-ui-evidence-unavailable"); }
  }
  private TestEvidence() {}
}
