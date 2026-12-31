package com.skyler.repofetch;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;

import com.skyler.repofetch.core.Engine;
import com.skyler.repofetch.core.FileNames;
import com.skyler.repofetch.core.Task;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.HashSet;
import java.util.Set;

/** SAF 目录中的 .part 文件。 */
final class SafPart implements Engine.Part {
    private static final String BAD_DIR = "无法写入下载目录，请重新选择下载位置";
    private final ContentResolver cr;
    private ParcelFileDescriptor pfd;
    private FileChannel channel;

    SafPart(ContentResolver cr) { this.cr = cr; }

    static String displayName(ContentResolver cr, Uri uri) {
        try (Cursor c = cr.query(uri, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            return c != null && c.moveToFirst() ? c.getString(0) : null;
        } catch (Exception e) {
            return null;
        }
    }

    static boolean delete(ContentResolver cr, String uri) {
        if (uri.isEmpty()) return true;
        try { return DocumentsContract.deleteDocument(cr, Uri.parse(uri)); }
        catch (Exception e) { return displayName(cr, Uri.parse(uri)) == null; }
    }

    @Override
    public boolean open(Task t) {
        if (t.partUri.isEmpty()) return false;
        Uri uri = Uri.parse(t.partUri);
        if (!t.partName.equals(displayName(cr, uri))) return false;
        try {
            attach(uri);
            return true;
        } catch (Exception e) {
            close();
            return false;
        }
    }

    private void attach(Uri uri) throws IOException {
        pfd = cr.openFileDescriptor(uri, "rw");
        if (pfd == null) throw new Engine.Fail(BAD_DIR);
        channel = new FileOutputStream(pfd.getFileDescriptor()).getChannel();
    }

    @Override
    public void create(Task t) throws IOException {
        close();
        if (!t.partUri.isEmpty() && t.partName.equals(displayName(cr, Uri.parse(t.partUri)))) delete(cr, t.partUri);
        t.partUri = "";
        try {
            Uri tree = Uri.parse(t.treeUri);
            Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            Uri doc = DocumentsContract.createDocument(cr, dir, "application/octet-stream", t.fileName + ".part");
            if (doc == null) throw new Engine.Fail(BAD_DIR);
            t.partUri = doc.toString();
            t.partName = String.valueOf(displayName(cr, doc));
            attach(doc);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new Engine.Fail(BAD_DIR);
        }
    }

    @Override
    public long length() throws IOException { return channel.size(); }

    @Override
    public void write(long position, byte[] buffer, int count) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(buffer, 0, count);
        while (b.hasRemaining()) position += channel.write(b, position);
    }

    @Override
    public void truncate(long size) throws IOException { channel.truncate(size); }

    @Override
    public void close() {
        try { if (channel != null) channel.close(); } catch (IOException ignored) { }
        try { if (pfd != null) pfd.close(); } catch (IOException ignored) { }
        channel = null;
        pfd = null;
    }

    /** 改为最终文件名，不覆盖已有文件。返回 {uri, 系统实际文件名}。 */
    static String[] finish(ContentResolver cr, Task t) throws Exception {
        Uri tree = Uri.parse(t.treeUri);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Set<String> names = new HashSet<>();
        try (Cursor c = cr.query(children, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            while (c != null && c.moveToNext()) names.add(String.valueOf(c.getString(0)).toLowerCase(java.util.Locale.ROOT));
        }
        String name = t.fileName;
        for (int n = 1; names.contains(name.toLowerCase(java.util.Locale.ROOT)); n++) name = FileNames.numbered(t.fileName, n);
        Uri result = DocumentsContract.renameDocument(cr, Uri.parse(t.partUri), name);
        if (result == null) result = Uri.parse(t.partUri);
        String actual = displayName(cr, result);
        if (actual == null || actual.endsWith(".part")) throw new IOException("系统未完成改名");
        return new String[]{result.toString(), actual};
    }
}
