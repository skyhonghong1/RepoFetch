package com.skyler.repofetch.core;

/** 一个未完成任务的全部可持久化状态。 */
public final class Task {
    public static final int RUNNING = 0, PAUSED = 1, RETRYING = 2, FAILED = 3;
    public static final int PARTS = 8;

    public String id, url, fileName, owner = "", repo = "", tag = "";
    public String treeUri = "", dirName = "", partUri = "", partName = "", mime = "";
    public String mirrorPrefix = "";
    public boolean stripScheme;
    public volatile int state = RUNNING;
    public volatile long total = -1;
    public volatile long downloaded;
    /** segDone[i] 为第 i 段已写字节；长度 0 表示还没分段。 */
    public volatile long[] segDone = new long[0];
    public boolean ranged;
    public String etag = "", lastModified = "", sourceHost = "", error = "";
    public volatile int retry;
    public volatile long speed;

    public Mirror mirror() { return new Mirror("", mirrorPrefix, stripScheme); }

    public void useMirror(Mirror m) { mirrorPrefix = m.prefix; stripScheme = m.stripScheme; }

    public long segStart(int i) { return total / segDone.length * i; }

    public long segEnd(int i) {
        return i == segDone.length - 1 ? total - 1 : total / segDone.length * (i + 1) - 1;
    }

    public void sumProgress() {
        long s = 0;
        for (long d : segDone) s += d;
        downloaded = s;
    }

    public void resetProgress() {
        segDone = new long[0]; downloaded = 0; etag = ""; lastModified = ""; total = -1; ranged = false;
    }
}
