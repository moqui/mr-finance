// This software is in the public domain under CC0 1.0 Universal plus a Grant of Patent License.
package org.moqui.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.util.AtomicFile;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** A native editor. Only typed details and explicitly selected diagnostics are submitted. */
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
    private final CheckBox attach;
    private final Activity host;
    private final EditText title, body;
    private final TextView status;
    private final AlertDialog dialog;
    private String destination;
    private String operation, previous;
    private boolean sending;
    private Button submit, settingsLink;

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
        // Retire the old encrypted draft without ever reading its contents.
        IO.execute(() -> new AtomicFile(new File(owner.getNoBackupFilesDir(), ALIAS)).delete());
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
        note.setText("Leave out personal details and passwords. Closing clears this report.");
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
        attach.setEnabled(!snapshot().isEmpty());
        attach.setTextColor(ink);
        options.addView(attach);
        optIn.setOnCheckedChangeListener((b, checked) -> {
            consent(checked);
            if (!checked) attach.setChecked(false);
            attach.setEnabled(checked && !snapshot().isEmpty());
        });

        Button setup = settingsLink = action(form,"Set up reports",null);
        setup.setBackgroundColor(paper);
        setup.setTextColor(teal);
        setup.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        status = new TextView(context);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setText("Checking report settings…");
        status.setTextColor(muted);
        status.setTextSize(14);
        status.setPadding(0,0,0,pad/2);

        Button copy = submit = action(form,"Submit", v -> submitReport());
        copy.setBackground(surface(teal,teal,pad));
        copy.setTextColor(paper);
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(paper);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1f));
        form.removeView(copy);
        status.setPadding(pad,pad/3,pad,0);
        panel.addView(status);
        LinearLayout.LayoutParams footer = new LinearLayout.LayoutParams(-1,-2);
        footer.setMargins(pad,pad/2,pad,pad/2);
        panel.addView(copy,footer);
        dialog = builder.setView(panel).setNegativeButton("Close",null).create();
        dialog.setOnDismissListener(ignored -> {
            previous = operation = null;
            title.getText().clear();
            body.getText().clear();
        });
        if (Build.VERSION.SDK_INT >= 26) scroll.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 29) scroll.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setup.setVisibility(View.GONE);
        copy.setEnabled(false);
        IO.execute(() -> {
            String preset = bundled(owner);
            String saved = owner.getSharedPreferences("report-form",0).getString("link",null);
            owner.runOnUiThread(() -> {
                if (!dialog.isShowing()) return;
                setup.setVisibility(preset == null ? View.VISIBLE : View.GONE);
                configure(setup,copy,preset == null ? saved : preset);
            });
        });
        setup.setOnClickListener(v -> editRoute(setup,copy));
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

    private void submitReport() {
        if (sending || destination == null) return;
        if (!dialog.isShowing() || !dialog.getWindow().getDecorView().hasWindowFocus()) return;
        String detail = body.getText().toString().trim();
        if (detail.isEmpty()) {
            body.setError("Describe what went wrong first.");
            body.requestFocus();
            return;
        }
        String summary = title.getText().toString().trim();
        if (summary.isEmpty()) {
            String first = detail.split("[\r\n]",2)[0];
            summary = first.substring(0,first.offsetByCodePoints(0,Math.min(80,first.codePointCount(0,first.length()))));
        }
        String trail = attach.isChecked() ? snapshot() : "";
        try {
            Uri route = Uri.parse(destination);
            String path = route.getPath();
            int split = path.indexOf('/',1);
            String project = path.substring(split+1,path.indexOf("/-/issues/report"));
            String endpoint = route.buildUpon().path(path.substring(0,split)+"/-/do/submitReport").fragment(null).build().toString();
            JSONObject packet = new JSONObject().put("format","local.issue.v1").put("project",project)
                .put("title",summary).put("body",detail).put("confidential",true);
            if (!trail.isEmpty()) packet.put("trace", trail);
            String content = endpoint + packet.toString();
            if (!content.equals(previous)) {
                operation = UUID.randomUUID().toString();
                previous = content;
            }
            String id = operation;
            String json = packet.put("operationId",id).toString();
            busy(true);
            status.setText("Submitting anonymously…");
            IO.execute(() -> {
                boolean accepted = send(endpoint,json,id);
                host.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    busy(false);
                    if (accepted) {
                        dialog.dismiss();
                        Toast.makeText(host,"Report submitted",Toast.LENGTH_LONG).show();
                    } else {
                        status.setText("No confirmation. Check your connection and try again.");
                        submit.setText("Retry");
                    }
                });
            });
        } catch (Exception failure) {
            busy(false);
            status.setText("Check report settings and try again.");
        }
    }

    private void busy(boolean value) {
        sending = value;
        for (View field : new View[]{title,body,submit,settingsLink}) field.setEnabled(!value);
        attach.setEnabled(!value && !snapshot().isEmpty());
        submit.setText(value ? "Submitting…" : "Submit");
    }

    static boolean send(String endpoint, String json, String id) {
        javax.net.ssl.HttpsURLConnection connection = null;
        try {
            connection = (javax.net.ssl.HttpsURLConnection)new java.net.URL(endpoint).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("X-App-Report","1");
            connection.setRequestProperty("Accept","application/json");
            connection.setRequestProperty("Content-Type","application/x-www-form-urlencoded; charset=UTF-8");
            byte[] bytes = ("packet=" + java.net.URLEncoder.encode(json,"UTF-8")).getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
            if (connection.getResponseCode() != 200) return false;
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] block = new byte[512];
                for (int n; (n=in.read(block)) != -1;) {
                    if (buffer.size()+n > 2048) return false;
                    buffer.write(block,0,n);
                }
                JSONObject receipt = new JSONObject(buffer.toString("UTF-8"));
                return Boolean.TRUE.equals(receipt.opt("accepted")) && id.equals(receipt.opt("operationId"));
            }
        } catch (Exception unavailable) { return false; }
        finally { if (connection != null) connection.disconnect(); }
    }

    static boolean validRoute(String value) {
        return value != null && value.matches("https://[A-Za-z0-9.-]+(?::[0-9]{1,5})?/[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-][a-zA-Z0-9._-]*){2,5}/-/issues/report(?:#[a-z][a-z0-9-]{0,31}\\.issue\\.v1)?");
    }

    private static String bundled(Context context) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                context.getAssets().open("report-endpoint.txt"), StandardCharsets.UTF_8))) {
            String value = in.readLine();
            return validRoute(value) && in.readLine() == null ? value : null;
        } catch (IOException absent) { return null; }
    }

    private void configure(Button setup, Button copy, String value) {
        destination = validRoute(value) ? value : null;
        setup.setText(destination == null ? "Set up reports" : "Change destination");
        copy.setEnabled(destination != null);
        copy.setText("Submit");
        status.setText(destination == null ? "Choose a destination to enable reports." :
            "Anonymous · Confidential · " + Uri.parse(destination).getHost());
    }

    private void editRoute(Button setup, Button copy) {
        EditText link = new EditText(host);
        link.setHint("Paste your project setup link");
        link.setSingleLine(true);
        link.setSaveEnabled(false);
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (Build.VERSION.SDK_INT >= 26) link.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (destination != null) link.setText(destination);
        AlertDialog editor = new AlertDialog.Builder(host).setTitle("Report destination")
            .setMessage("Use a trusted HTTPS setup link for this app. Only the link is saved.")
            .setView(link).setPositiveButton("Save",null).setNegativeButton("Cancel",null)
            .setNeutralButton("Remove",(d,i) -> {
                host.getSharedPreferences("report-form",0).edit().clear().apply();
                configure(setup,copy,null);
            }).show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = link.getText().toString().trim();
            if (!validRoute(value)) {
                link.setError("Paste the complete setup link, from your administrator.");
                return;
            }
            host.getSharedPreferences("report-form",0).edit().putString("link",value).apply();
            configure(setup,copy,value);
            editor.dismiss();
        });
    }
}
