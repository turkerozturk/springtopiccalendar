package com.turkerozturk.dtt.mobile;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Private SQLite storage. Keys are opaque profile IDs, ISO days and operational labels.
 * Values, including pending files, are authenticated separately and bound to their storage key. */
final class DeviceVault extends SQLiteOpenHelper implements Vault {
    private static final String ALIAS = "dtt.mobile.v1";
    private static final int BLOCK = 256 * 1024;
    private static DeviceVault instance;
    private SecretKey secret;

    static synchronized DeviceVault open(Context context) {
        if (instance == null) instance = new DeviceVault(context.getApplicationContext());
        return instance;
    }

    private DeviceVault(Context context) { super(context, "local.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE vault(k TEXT NOT NULL, part INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(k,part))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Desteklenmeyen veritabanı sürümü");
    }

    private SecretKey key() throws GeneralSecurityException, IOException {
        if (secret != null) return secret;
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        secret = (SecretKey) store.getKey(ALIAS, null);
        if (secret == null) {
            try (Cursor rows = getReadableDatabase().rawQuery("SELECT 1 FROM vault LIMIT 1", null)) {
                if (rows.moveToFirst()) throw new GeneralSecurityException("Missing device key");
            }
            KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
            secret = generator.generateKey();
        }
        return secret;
    }

    private byte[] crypt(String name, byte[] bytes, boolean encrypt) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] aad = name.getBytes(StandardCharsets.UTF_8);
            if (encrypt) {
                cipher.init(Cipher.ENCRYPT_MODE, key());
                cipher.updateAAD(aad);
                byte[] iv = cipher.getIV();
                if (iv.length != 12) throw new GeneralSecurityException("Invalid IV");
                byte[] result = Arrays.copyOf(iv, 12 + cipher.getOutputSize(bytes.length));
                int count = cipher.doFinal(bytes, 0, bytes.length, result, 12);
                return count + 12 == result.length ? result : Arrays.copyOf(result, count + 12);
            }
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, bytes, 0, 12));
            cipher.updateAAD(aad);
            return cipher.doFinal(bytes, 12, bytes.length - 12);
        } catch (GeneralSecurityException | IOException failure) {
            throw new IllegalStateException("Cihaz anahtarına veya şifreli veriye erişilemedi.", failure);
        }
    }

    @Override public synchronized byte[] read(String name) {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT data FROM vault WHERE k=? ORDER BY part",
                new String[]{name})) {
            if (!cursor.moveToFirst()) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            do {
                byte[] part = cursor.getBlob(0);
                bytes.write(part, 0, part.length);
            } while (cursor.moveToNext());
            return crypt(name, bytes.toByteArray(), false);
        }
    }

    @Override public synchronized List<String> keys(String prefix) {
        List<String> keys = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT k FROM vault WHERE part=0 AND k LIKE ? ORDER BY k",
                new String[]{prefix + "%"})) {
            while (rows.moveToNext()) keys.add(rows.getString(0));
        }
        return keys;
    }

    @Override public synchronized void write(String name, byte[] value) {
        byte[] sealed = value == null ? null : crypt(name, value, true);
        atomic(() -> {
            SQLiteDatabase db = getWritableDatabase();
            db.delete("vault", "k=?", new String[]{name});
            // CursorWindow on older Android versions cannot hold a whole picture.
            if (sealed != null) for (int pos = 0; pos < sealed.length; pos += BLOCK) {
                byte[] part = Arrays.copyOfRange(sealed, pos, Math.min(pos + BLOCK, sealed.length));
                db.execSQL("INSERT INTO vault VALUES (?,?,?)", new Object[]{name, pos / BLOCK, part});
            }
        });
    }

    @Override public synchronized void atomic(Runnable changes) {
        SQLiteDatabase db = getWritableDatabase();
        if (db.inTransaction()) { changes.run(); return; }
        db.beginTransaction();
        try {
            changes.run();
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
}
