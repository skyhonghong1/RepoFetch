package com.skyler.repofetch.core;

/** 一个未完成任务的全部可持久化状态。 */
public final class Task {
    public static final int RUNNING = 0, PAUSED = 1, RETRYING = 2, FAILED = 3;
    public static final int DEFAULT_CONNECTIONS = 32;

    /** 一个下载分块 [start, end]；end = -1 表示总大小未知。 */
    public static final class Block {
        public final long start;
        public volatile long end, done;

        public Block(long start, long end, long done) { this.start = start; this.end = end; this.done = done; }

        public boolean finished() { return end >= 0 && done >= end - start + 1; }
    }


    public String id, url, fileName, owner = "", repo = "", tag = "";
    public String treeUri = "", dirName = "", partUri = "", partName = "", mime = "";
    public String mirrorPrefix = "";
    public boolean stripScheme;
    public volatile int state = RUNNING;
    public volatile long total = -1;
    public volatile long downloaded;
    /** 写时复制：分裂分块时整体替换数组，界面线程可直接遍历。 */
    public volatile Block[] blocks = new Block[0];
    /** 正在传输的连接数，仅用于显示。 */
    public volatile int connections;
    public boolean ranged;
    public String etag = "", lastModified = "", sourceHost = "", error = "";
    public volatile int retry;
    public volatile long speed;

    public Mirror mirror() { return new Mirror("", mirrorPrefix, stripScheme); }

    public void useMirror(Mirror m) { mirrorPrefix = m.prefix; stripScheme = m.stripScheme; }

    public void sumProgress() {
        long s = 0;
        for (Block b : blocks) s += b.done;
        downloaded = s;
    }

    /** 持久化格式：start,end,done 三个一组。 */
    public synchronized long[] saveBlocks() {
        Block[] list = blocks;
        long[] out = new long[list.length * 3];
        for (int i = 0; i < list.length; i++) {
            out[i * 3] = list[i].start;
            out[i * 3 + 1] = list[i].end;
            out[i * 3 + 2] = list[i].done;
        }
        return out;
    }

    public void loadBlocks(long[] v) {
        Block[] list = new Block[v.length / 3];
        for (int i = 0; i < list.length; i++) list[i] = new Block(v[i * 3], v[i * 3 + 1], v[i * 3 + 2]);
        blocks = list;
    }

    /** 读取 2.0.0 的等分进度。 */
    public void loadEqualSegments(long[] done) {
        int n = done.length;
        if (n == 0) return;
        Block[] list = new Block[n];
        long size = total > 0 ? total / n : 0;
        for (int i = 0; i < n; i++) {
            long end = total < 0 ? -1 : i == n - 1 ? total - 1 : size * (i + 1) - 1;
            list[i] = new Block(size * i, end, done[i]);
        }
        blocks = list;
    }

    public void resetProgress() {
        blocks = new Block[0]; downloaded = 0; etag = ""; lastModified = ""; total = -1; ranged = false;
    }
}
