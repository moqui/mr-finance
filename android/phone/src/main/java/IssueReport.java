// This software is in the public domain under CC0 1.0 Universal plus a Grant of Patent License.
package org.moqui.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputFilter;
import android.text.InputType;
import android.util.AtomicFile;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** A native editor. No page, screenshot, account, keyboard or log data is read or sent. */
public final class IssueReport {
    private static final String ALIAS = "issue-report-v1";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    // Volatile session only. No account, screen text, URL, key, or exception data.
    private static final java.util.ArrayDeque<String> events = new java.util.ArrayDeque<>();
    private static boolean diagnostics;
    private static long last;
    static synchronized void consent(boolean on) {
        if (on != diagnostics) { events.clear(); last = 0; }
        diagnostics = on;
    }
    public static synchronized void trace(String code) {
        if (!diagnostics || code == null || !code.matches("A(0[1-9]|1[0-6])|E0[1-4]")) return;
        long now = System.nanoTime() / 1000000;
        if (last > 0 && now-last > 300000) { events.clear(); last = 0; }
        if (events.size() >= 20) events.removeFirst();
        events.addLast(code + "." + (last == 0 ? 0 : Math.min(60000, now-last)));
        last = now;
    }
    static synchronized String snapshot() {
        if (!diagnostics || System.nanoTime()/1000000-last > 300000) return "";
        StringBuilder text = new StringBuilder();
        for (String event : events) { if (text.length() > 0) text.append(","); text.append(event); }
        return text.toString();
    }
    private String frozenTrace = "";
    private final CheckBox attach;
    private final Activity host;
    private final AtomicFile file;
    private final EditText title, body;
    private final TextView status;
    private final Button save, remove;
    private final AlertDialog dialog;
    private String id, previousTitle, previousBody;

    public static void add(Activity host, PopupMenu menu) {
        menu.getMenu().add("Report an issue").setOnMenuItemClickListener(item -> { show(host); return true; });
    }

    public static Button menu(Activity host) {
        Button trigger = new Button(host, null, android.R.attr.borderlessButtonStyle);
        trigger.setText("⋮");
        trigger.setTextSize(24);
        trigger.setPadding(0,0,0,0);
        trigger.setContentDescription("More options");
        int width = Math.round(48 * host.getResources().getDisplayMetrics().density);
        trigger.setMinWidth(width);
        trigger.setMinimumWidth(width);
        trigger.setMinHeight(width);
        trigger.setMinimumHeight(width);
        trigger.setFilterTouchesWhenObscured(true);
        trigger.setOnClickListener(view -> {
            PopupMenu popup = new PopupMenu(host, view, Gravity.END);
            add(host, popup);
            popup.show();
        });
        return trigger;
    }

    public static void show(Activity host) {
        if (host.isFinishing() || host.isDestroyed()) return;
        new IssueReport(host);
    }

    private IssueReport(Activity owner) {
        host = owner;
        file = new AtomicFile(new File(host.getNoBackupFilesDir(), ALIAS));
        AlertDialog.Builder builder = new AlertDialog.Builder(host);
        Context context = builder.getContext();
        ScrollView scroll = new ScrollView(context);
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * context.getResources().getDisplayMetrics().density);
        form.setPadding(pad,pad/2,pad,pad/2);
        scroll.addView(form);
        TextView note = new TextView(context);
        note.setText("Only include what happened and what you expected. Omit personal details and secrets. " +
            "Anyone who can open this app can read its saved draft.");
        form.addView(note);
        CheckBox optIn = new CheckBox(context);
        optIn.setText("Remember the last 20 coded actions and errors for this session. No text or keys.");
        optIn.setChecked(diagnostics);
        form.addView(optIn);
        attach = new CheckBox(context);
        attach.setText("Include coded actions and timing in this report");
        attach.setEnabled(false);
        form.addView(attach);
        optIn.setOnCheckedChangeListener((b, checked) -> {
            consent(checked);
            if (!checked) { attach.setChecked(false); frozenTrace = ""; }
            attach.setEnabled(checked && !snapshot().isEmpty());
        });
        title = field(form, "Issue title", 200, false);
        body = field(form, "What went wrong?", 4000, true);
        status = new TextView(context);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setText("Opening draft…");
        form.addView(status);
        save = action(form,"Save draft", v -> persist());
        remove = action(form,"Delete draft", v -> new AlertDialog.Builder(host)
            .setMessage("Delete the saved issue and discard these edits?")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,i) -> delete()).show());
        dialog = builder.setTitle("Report an issue").setView(scroll).setNegativeButton("Close",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 26) scroll.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 29) scroll.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        dialog.show();
        enabled(false);
        IO.execute(() -> {
            try {
                JSONObject draft = null;
                try { draft = new JSONObject(decrypt(file.readFully())); }
                catch (FileNotFoundException absent) { if (file.getBaseFile().exists()) throw absent; }
                String prior = draft == null ? "" : draft.optString("trace", "");
                String summary = draft == null ? "" : draft.getString("title");
                String detail = draft == null ? "" : draft.getString("body");
                id = draft == null ? UUID.randomUUID().toString() : UUID.fromString(draft.getString("operationId")).toString();
                update(() -> {
                    frozenTrace = prior;
                    attach.setEnabled(!prior.isEmpty() || !snapshot().isEmpty());
                    attach.setChecked(!prior.isEmpty());
                    previousTitle = summary;
                    previousBody = detail;
                    title.setText(summary);
                    body.setText(detail);
                    enabled(true);
                    status.setText((summary.isEmpty() && detail.isEmpty() ? "" : "Saved on this device. ") + "Draft only. Nothing is sent.");
                });
            } catch (Exception e) {
                update(() -> { status.setText("Cannot read the draft. Close to keep it or delete it."); remove.setEnabled(true); });
            }
        });
    }

    private EditText field(LinearLayout parent, String label, int limit, boolean multi) {
        EditText field = new EditText(parent.getContext());
        field.setHint(label);
        field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS |
            (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setMinLines(multi ? 3 : 1);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        parent.addView(field);
        return field;
    }

    private Button action(LinearLayout form, String label, View.OnClickListener listener) {
        Button button = new Button(form.getContext());
        button.setText(label);
        button.setAllCaps(false);
        button.setFilterTouchesWhenObscured(true);
        button.setOnClickListener(listener);
        form.addView(button);
        return button;
    }

    private void enabled(boolean ready) {
        title.setEnabled(ready);
        body.setEnabled(ready);
        save.setEnabled(ready);
        remove.setEnabled(ready);
    }

    private void update(Runnable action) {
        host.runOnUiThread(() -> { if (dialog.isShowing() && !host.isDestroyed() && !host.isFinishing()) action.run(); });
    }

    private void delete() {
        enabled(false);
        IO.execute(() -> {
            file.delete();
            if (file.getBaseFile().exists()) {
                update(() -> { status.setText("Could not delete the draft."); remove.setEnabled(true); });
            } else update(dialog::dismiss);
        });
    }

    static String operation(String id, String oldTitle, String oldBody, String title, String body) {
        return title.equals(oldTitle) && body.equals(oldBody) ? id : UUID.randomUUID().toString();
    }

    private void persist() {
        String summary = title.getText().toString().trim(), detail = body.getText().toString().trim();
        enabled(false);
        final String trail = attach.isChecked() ? (frozenTrace.isEmpty() ? snapshot() : frozenTrace) : "";
        status.setText("Saving…");
        IO.execute(() -> {
            try {
                String current = operation(id, previousTitle, previousBody, summary, detail);
                if (!trail.equals(frozenTrace)) current = UUID.randomUUID().toString();
                JSONObject packet = new JSONObject().put("format","local.issue.v1").put("operationId",current)
                    .put("title",summary).put("body",detail).put("confidential",true);
                if (!trail.isEmpty()) packet.put("trace", trail);
                String json = packet.toString();
                frozenTrace = trail;
                write(json);
                id = current;
                previousTitle = summary;
                previousBody = detail;
                update(() -> {
                    enabled(true);
                    status.setText("Saved on this device. Nothing sent.");
                });
            } catch (Exception error) {
                update(() -> { enabled(true); status.setText("Could not save. Keep the editor open and retry."); });
            }
        });
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!create || store.containsAlias(ALIAS)) return (SecretKey)store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static String decrypt(byte[] bytes) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, bytes, 0, 12));
        return new String(cipher.doFinal(bytes, 12, bytes.length-12), StandardCharsets.UTF_8);
    }

    private void write(String json) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        byte[] sealed = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
        if (cipher.getIV().length != 12) throw new IOException();
        FileOutputStream out = file.startWrite();
        try {
            out.write(cipher.getIV());
            out.write(sealed);
            file.finishWrite(out);
        } catch (Exception e) {
            file.failWrite(out);
            throw e;
        }
    }
}
