package juloo.keyboard2.input;

/** Main-thread state for a verified stage waiting on the runtime queue. */
final class SetupActivation<T>
{
  private T staged, queued;

  void stage(T value) { staged = value; }

  T cancel()
  {
    T value = staged;
    staged = queued = null;
    return value;
  }

  T enqueue(boolean focused)
  {
    if (!focused || queued != null) return null;
    return queued = staged;
  }

  boolean claim(T value, boolean focused)
  {
    if (value == null || queued != value || staged != value) return false;
    queued = null;
    if (!focused) return false;
    staged = null;
    return true;
  }
}
