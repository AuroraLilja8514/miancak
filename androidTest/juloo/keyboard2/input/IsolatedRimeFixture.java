package juloo.keyboard2.input;

import android.content.Context;
import android.content.ContextWrapper;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;

/** Local test-only fixture. Import originals, catalogs and user data stay isolated. */
final class IsolatedRimeFixture
{
  static Context contextAt(Context app, File root)
  {
    return new ContextWrapper(app) {
      @Override public Context getApplicationContext() { return this; }
      @Override public File getFilesDir() { return root; }
    };
  }

  static RimeData.Paths seedIfSplit(Context app, Context isolated) throws Exception
  {
    if (!RimeData.hasDeliveryPlan(app)) return null;
    RimeData.Paths destination = RimeData.identity(isolated);
    if (destination.shared.exists() || destination.user.exists() ||
        RimeData.identity(app).shared.equals(destination.shared))
      throw new IOException("Expected a fresh isolated Rime fixture");
    try
    {
      RimeData.bundled(isolated);
      throw new AssertionError("Fresh split fixture unexpectedly contained the pack");
    }
    catch (WanxiangInstall.SetupRequired expected) { /* Negative control before seeding. */ }
    RimeData.Paths source = RimeData.bundled(app);
    // Only the immutable .gram may be hard-linked by this copy. The destructive
    // test explicitly checks that its dictionary is a different inode.
    RimeData.copyBundled(source.shared, destination.shared);
    Files.copy(new File(source.shared, "manifest.json").toPath(),
        new File(destination.shared, "manifest.json").toPath());
    RimeData.Paths seeded = RimeData.bundled(isolated);
    if (!seeded.shared.equals(destination.shared) || !seeded.user.equals(destination.user))
      throw new IOException("Verified locally seeded pack did not match isolated paths");
    return source;
  }

  static void restoreAsset(RimeData.Paths source, File destination, String name) throws Exception
  {
    File immutable = RimeData.managedFile(source.shared, name);
    RimeAssetInstaller.install(destination, name, RimeData.manifest(source.shared).getString(name),
        () -> new FileInputStream(immutable));
  }

  static void remove(File file) throws IOException
  {
    if (Files.isDirectory(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
    {
      File[] children = file.listFiles();
      if (children == null) throw new IOException("Could not list isolated Rime fixture");
      for (File child : children) remove(child);
    }
    Files.deleteIfExists(file.toPath());
  }
  private IsolatedRimeFixture() {}
}
