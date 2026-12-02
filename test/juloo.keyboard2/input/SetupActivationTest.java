package juloo.keyboard2.input;

import org.junit.Test;
import static org.junit.Assert.*;

public class SetupActivationTest
{
  @Test public void lostFocusDefersWithoutConsumingStage()
  {
    SetupActivation<Object> gate = new SetupActivation<>();
    Object stage = new Object();
    gate.stage(stage);
    assertNull(gate.enqueue(false));
    assertSame(stage, gate.enqueue(true));
    assertNull(gate.enqueue(true));
    assertFalse(gate.claim(stage, false));
    assertFalse(gate.claim(stage, true));
    assertSame(stage, gate.enqueue(true));
    assertTrue(gate.claim(stage, true));
    assertFalse(gate.claim(stage, true));
    assertNull(gate.enqueue(true));
  }

  @Test public void cancelledQueuedWorkCannotClaimReplacement()
  {
    SetupActivation<Object> gate = new SetupActivation<>();
    Object oldStage = new Object(), newStage = new Object();
    gate.stage(oldStage);
    assertSame(oldStage, gate.enqueue(true));
    assertSame(oldStage, gate.cancel());
    gate.stage(newStage);
    assertSame(newStage, gate.enqueue(true));
    assertFalse(gate.claim(oldStage, true));
    assertTrue(gate.claim(newStage, true));
    assertNull(gate.cancel());
  }
}
