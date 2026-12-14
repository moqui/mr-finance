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
        boolean dark = (context.getResources().getConfiguration().uiMode & 48) == 32;
        int ink = dark ? 0xffe7f3f3 : 0xff172b35;
        int muted = dark ? 0xffb4c8c8 : 0xff48606b;
        int paper = dark ? 0xff16292e : 0xfffafcfc;
        int teal = dark ? 0xff88dfd2 : 0xff006d68;
        int line = dark ? 0xff465e61 : 0xffb5caca;
        form.setPadding(pad,pad,pad,pad);
        form.setBackgroundColor(paper);
        TextView heading = new TextView(context);
        heading.setText("Report an issue");
        heading.setTextSize(24);
        heading.setTextColor(ink);
        heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        form.addView(heading);
        TextView note = new TextView(context);
        note.setText("Leave out personal details and passwords. Anyone with access to this app can read your draft.");
        note.setTextColor(muted);
        note.setTextSize(14);
        note.setPadding(0,pad/3,0,pad);
        form.addView(note);
        body = field(form, "What went wrong?", 4000, true);
        title = field(form, "Short title (optional)", 200, false);
        for (EditText input : new EditText[]{body,title}) {
            input.setTextColor(ink);
            input.setHintTextColor(muted);
            input.setTextSize(16);
            input.setPadding(pad*2/3,pad*2/3,pad*2/3,pad*2/3);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1,-2);
            size.bottomMargin=pad/2;
            input.setLayoutParams(size);
            input.setBackground(surface(paper,line,pad));
            input.setOnFocusChangeListener((v,on) -> v.setBackground(surface(paper,on ? teal : line,pad)));
        }
        Button settings = action(form,"Diagnostics  ＋",null);
        settings.setBackgroundColor(paper);
        settings.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        settings.setTextColor(teal);
        LinearLayout options = new LinearLayout(context);
        options.setOrientation(LinearLayout.VERTICAL);
        options.setVisibility(View.GONE);
        form.addView(options);
        settings.setOnClickListener(v -> {
            boolean show = options.getVisibility() != View.VISIBLE;
            options.setVisibility(show ? View.VISIBLE : View.GONE);
            settings.setText(show ? "Diagnostics  −" : "Diagnostics  ＋");
        });
        CheckBox optIn = new CheckBox(context);
        optIn.setText("Remember the last 20 coded actions and errors for this session. No text or keys.");
        optIn.setChecked(diagnostics);
        optIn.setTextColor(ink);
        options.addView(optIn);
        attach = new CheckBox(context);
        attach.setText("Include coded actions and timing in this report");
        attach.setEnabled(false);
        attach.setTextColor(ink);
        options.addView(attach);
        optIn.setOnCheckedChangeListener((b, checked) -> {
            consent(checked);
            if (!checked) { attach.setChecked(false); frozenTrace = ""; }
            attach.setEnabled(checked && !snapshot().isEmpty());
        });

        status = new TextView(context);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setText("Opening draft…");
        status.setTextColor(muted);
        status.setTextSize(14);
        status.setPadding(0,0,0,pad/2);
        form.addView(status);
        save = action(form,"Save draft", v -> persist());
        remove = action(form,"Delete draft", v -> new AlertDialog.Builder(host)
            .setMessage("Delete the saved issue and discard these edits?")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,i) -> delete()).show());
        save.setBackground(surface(teal,teal,pad));
        save.setTextColor(paper);
        remove.setBackgroundColor(paper);
        remove.setTextColor(dark ? 0xffffb5bc : 0xffa52b38);
        remove.setVisibility(View.GONE);
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(paper);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1f));
        form.removeView(save);
        LinearLayout.LayoutParams footer = new LinearLayout.LayoutParams(-1,-2);
        footer.setMargins(pad,pad/2,pad,pad/2);
        panel.addView(save,footer);
        dialog = builder.setView(panel).setNegativeButton("Close",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 26) scroll.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 29) scroll.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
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
                    if (!summary.isEmpty() || !detail.isEmpty() || !prior.isEmpty()) remove.setVisibility(View.VISIBLE);
                    if (!prior.isEmpty() || diagnostics) settings.performClick();
                    frozenTrace = prior;
                    attach.setEnabled(!prior.isEmpty() || !snapshot().isEmpty());
                    attach.setChecked(!prior.isEmpty());
                    previousTitle = summary;
                    previousBody = detail;
                    title.setText(summary);
                    body.setText(detail);
                    enabled(true);
                    status.setText((summary.isEmpty() && detail.isEmpty() ? "" : "Saved on this device. ") + "Drafts stay on this device.");
                });
            } catch (Exception e) {
                update(() -> { status.setText("Cannot read the draft. Close to keep it or delete it."); remove.setVisibility(View.VISIBLE); remove.setEnabled(true); });
            }
        });
    }

    private static android.graphics.drawable.GradientDrawable surface(int color, int border, int pad) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(color);
        shape.setStroke(Math.max(1,pad/14),border);
        shape.setCornerRadius(pad/2f);
        return shape;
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
        button.setMinHeight(Math.round(48*form.getResources().getDisplayMetrics().density));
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
                update(() -> { status.setText("Could not delete the draft."); remove.setVisibility(View.VISIBLE); remove.setEnabled(true); });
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
                    remove.setVisibility(View.VISIBLE);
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
