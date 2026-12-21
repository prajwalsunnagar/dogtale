package com.dogtale.agent.workers;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.CallLog;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.dogtale.agent.storage.LocalDatabase;

public class MissedCallWorker extends Worker {
    private static final String TAG = "DogtaleMissedCalls";
    private static final String PREFS = "dogtale_call_scan";
    private static final String LAST_SCAN = "last_scan";

    public MissedCallWorker(@NonNull Context context,
                            @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();

        if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Call-log permission is not granted.");
            return Result.failure();
        }

        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long scanStart = prefs.getLong(LAST_SCAN, System.currentTimeMillis());
        long scanEnd = System.currentTimeMillis();

        String[] projection = {
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.TYPE
        };

        String selection = CallLog.Calls.TYPE + "=? AND "
                + CallLog.Calls.DATE + ">=? AND "
                + CallLog.Calls.DATE + "<=?";
        String[] selectionArgs = {
                String.valueOf(CallLog.Calls.MISSED_TYPE),
                String.valueOf(Math.max(0L, scanStart - 120_000L)),
                String.valueOf(scanEnd)
        };

        try (Cursor cursor = context.getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                CallLog.Calls.DATE + " ASC")) {

            if (cursor == null) return Result.retry();

            int idIndex = cursor.getColumnIndexOrThrow(CallLog.Calls._ID);
            int numberIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER);
            int nameIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME);
            int dateIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE);
            int durationIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DURATION);

            LocalDatabase database = LocalDatabase.getInstance(context);

            while (cursor.moveToNext()) {
                long callLogId = cursor.getLong(idIndex);
                String number = cursor.isNull(numberIndex) ? "" : cursor.getString(numberIndex);
                String name = cursor.isNull(nameIndex) ? "" : cursor.getString(nameIndex);
                long date = cursor.getLong(dateIndex);
                long duration = cursor.getLong(durationIndex);

                long inserted = database.saveMissedCall(
                        callLogId, number, name, date, duration);
                if (inserted != -1L) {
                    Log.i(TAG, "New missed call stored locally.");
                }
            }
        } catch (SecurityException exception) {
            Log.e(TAG, "Android denied access to the call log.", exception);
            return Result.failure();
        } catch (Exception exception) {
            Log.e(TAG, "Missed-call scan failed.", exception);
            return Result.retry();
        }

        prefs.edit().putLong(LAST_SCAN, scanEnd).apply();
        return Result.success();
    }
}