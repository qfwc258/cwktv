package com.fongmi.vodplus.host;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 原生文件提供者（无 androidx 依赖）：为系统安装器提供应用内更新 APK 的 content:// URI。
 * 仅允许访问 externalCacheDir/updates 目录下的文件，防止路径穿越。
 */
public final class UpdateFileProvider extends ContentProvider {
    public static final String AUTHORITY = "org.jmwpower.duojuktv.fileprovider";

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains("\\") || !name.endsWith(".apk")) {
            throw new FileNotFoundException("非法文件名");
        }
        File dir = new File(getContext().getExternalCacheDir() != null
            ? getContext().getExternalCacheDir() : getContext().getCacheDir(), "updates");
        File apk = new File(dir, name);
        if (!apk.isFile()) throw new FileNotFoundException(apk.getAbsolutePath());
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return "application/vnd.android.package-archive"; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
