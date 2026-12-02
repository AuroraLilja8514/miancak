package juloo.keyboard2.input;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** One native worker across IME service recreation and vocabulary settings. */
public final class WordTableRuntime
{
  public interface Operation { void run(WordTableStore store) throws Exception; }
  public static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> new Thread(r, "MIANCAK-Rime"));
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static WeakReference<InputController> controller = new WeakReference<>(null);
  private static final List<Runnable> listeners = new ArrayList<>();
  private static final ArrayDeque<Runnable> queued = new ArrayDeque<>();
  public static WordTableStore.View view;
  public static boolean busy;
  private static boolean updating;
  public static String error = "";
  public static void register(InputController value)
  { controller = new WeakReference<>(value); if (updating) value.holdForExternalUpdate(); }
  public static void unregister(InputController value) { if (controller.get() == value) controller.clear(); }
  public static void observe(Runnable listener) { listeners.add(listener); listener.run(); }
  public static void forget(Runnable listener) { listeners.remove(listener); }
  private static void publish() { for (Runnable listener : new ArrayList<>(listeners)) listener.run(); }

  public static CompositionEngine createEngine(Context context) throws Exception
  {
    long started = android.os.SystemClock.elapsedRealtime();
    android.util.Log.i("MIANCAK-Rime", "Preparing offline input");
    WordTableStore store;
    try { store = new WordTableStore(context); }
    catch (java.io.IOException unavailable) { throw new OfflineDataException(unavailable); }
    for (int attempt = 0; ; attempt++)
    {
      try
      {
        CompositionEngine engine = new RimeEngine(store.currentPaths());
        android.util.Log.i("MIANCAK-Rime", "Offline input ready after "
            + (android.os.SystemClock.elapsedRealtime() - started) + " ms; attempt=" + (attempt + 1));
        return engine;
      }
      catch (RuntimeException unavailable)
      {
        android.util.Log.w("MIANCAK-Rime", "Offline initialization failed; attempt=" + (attempt + 1), unavailable);
        if (attempt == 2) throw unavailable; store.recover();
      }
    }
  }
  public static void refresh(Context context) { if (!busy) run(context, false, store -> {}); }
  public static void run(Context context, boolean changesEngine, Operation operation)
  {
    Context app = context.getApplicationContext();
    runTask(app, changesEngine, () -> true, () -> operation.run(new WordTableStore(app)), failure -> {});
  }

  static void activateResources(Context app, BooleanSupplier claim, InputController.Maintenance install,
                                InputController.MaintenanceListener completed)
  { runTask(app, true, claim, install, completed); }

  private static void runTask(Context app, boolean changesEngine, BooleanSupplier claim, InputController.Maintenance operation,
                              InputController.MaintenanceListener completed)
  {
    if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Settings API belongs to UI");
    // Returning from DocumentsUI starts the activity (and its refresh) before
    // onActivityResult. Never discard that explicit import behind a refresh.
    if (busy) { queued.add(() -> runTask(app, changesEngine, claim, operation, completed)); return; }
    if (!claim.getAsBoolean()) return;
    busy = true; updating = changesEngine; error = ""; publish();
    InputController current = controller.get();
    if (changesEngine && current != null)
      current.reconfigure(operation, failure -> finish(app, failure, completed));
    else WORKER.execute(() -> {
      String failure = "";
      try { operation.run(); }
      catch (Exception | LinkageError invalid) { failure = detail(invalid); }
      final String result = failure;
      UI.post(() -> finish(app, result, completed));
    });
  }
  private static void finish(Context context, String failure, InputController.MaintenanceListener completed)
  {
    WORKER.execute(() -> {
      WordTableStore.View next = view; String issue = failure;
      try { next = new WordTableStore(context).view(); }
      catch (Exception invalid) { if (issue.isEmpty()) issue = detail(invalid); }
      final WordTableStore.View result = next; final String message = issue;
      UI.post(() -> {
        view = result; error = message; busy = false; updating = false;
        InputController current = controller.get(); if (current != null) current.releaseExternalUpdate();
        while (!busy && !queued.isEmpty()) queued.remove().run();
        if (!busy) publish();
        completed.completed(failure);
      });
    });
  }
  private static String detail(Throwable failure)
  { String text = failure.getMessage(); return text == null ? failure.getClass().getSimpleName() : text.substring(0, Math.min(text.length(), 1024)); }
  private WordTableRuntime() {}
}
