package org.campusscan.preview;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScanGateTest {
    @Test public void visibleCodeDoesNotRelaunchWhenUserReturns(){
        ScanGate g=new ScanGate();assertTrue(g.observe("device-a",100));
        assertFalse(g.observe("device-a",200));assertFalse(g.observe("device-a",20000));
    }
    @Test public void transientFrameLossDoesNotRearm(){
        ScanGate g=new ScanGate();g.observe("device-a",100);
        assertFalse(g.observe(null,200));assertFalse(g.observe(null,1100));
        assertFalse(g.observe("device-a",1150));
    }
    @Test public void removedCodeRearmsAndDifferentDeviceIsImmediate(){
        ScanGate g=new ScanGate();g.block("device-a");
        g.observe(null,100);g.observe(null,1100);
        assertTrue(g.observe("device-a",1200));assertTrue(g.observe("device-b",1201));
    }
}
