package org.campusscan.preview;

/** Rearm a camera code only after it has been absent for a full second. */
public final class ScanGate {
    private String blocked;
    private long absentSince=-1;
    public boolean observe(String value,long now) {
        if(value==null) {
            if(absentSince<0) absentSince=now;
            if(now-absentSince>=1000) blocked=null;
            return false;
        }
        absentSince=-1;
        if(value.equals(blocked)) return false;
        blocked=value;
        return true;
    }
    public void block(String value) { blocked=value;absentSince=-1; }
}
