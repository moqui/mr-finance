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
    private static final Diagnostics recorder = new Diagnostics();
    static long now() { return System.nanoTime()/1000000L; }
    private static final String ENABLED="report-telemetry";
    private static volatile Context application;
    private static volatile long revision;
    public static synchronized void initialize(Context host) {
        if (application!=null) return;
        Context app=host.getApplicationContext();
        if (app==null) return;
        application=app;
        loadPreference(app);
    }
    private static synchronized void loadPreference(Context app) {
        long ticket=++revision;
        IO.execute(()->{
            try {
                android.content.SharedPreferences prefs=app.getSharedPreferences("report-form",0);
                String preset=bundled(app);
                String url=preset!=null?preset:prefs.getString("link",null);
                boolean enabled=prefs.getBoolean(ENABLED,true);
                synchronized(IssueReport.class) {
                    if (revision==ticket) recorder.reports(enabled,url,now());
                }
            } catch(RuntimeException locked) { synchronized(IssueReport.class){ if(revision==ticket)application=null; } }
        });
    }
    public static synchronized void stopSharing() {
        recorder.stop();
        if (application!=null)loadPreference(application);
    }
    private Switch telemetry;
    private long captured;
    private boolean configuring;
    private void preference(boolean enabled) {
        if(configuring)return;
        synchronized(IssueReport.class){
            revision++;
            host.getSharedPreferences("report-form",0).edit().putBoolean(ENABLED,enabled).apply();
            recorder.reports(enabled,destination,now());
        }
        capture();
        if(!enabled)status.setText("Telemetry off. Activity cleared. You can still send a report.");
        else status.setText("Telemetry on. Only new activity can be included.");
    }
    private void capture() {
        captured=recorder.version();
        preview=recorder.snapshot(destination,now());
        attach.setChecked(telemetry.isChecked() && !preview.isEmpty());
        attach.setEnabled(!preview.isEmpty());
    }
    public static void trace(String code) {
        long token=recorder.record(code,now());
        if (token >= 0) new android.os.Handler(android.os.Looper.getMainLooper())
            .postDelayed(() -> IO.execute(() -> recorder.flush(token)),5000);
    }
    private String preview="";
    private Spinner reason;
    private boolean recordingRetry;
    static String endpoint(String url) {
        Uri route=Uri.parse(url);
        String path=route.getPath();
        return route.buildUpon().path(path.substring(0,path.indexOf('/',1))+"/-/do/submitReport").fragment(null).build().toString();
    }
    static JSONObject packet(String url,String format) throws Exception {
        String path=Uri.parse(url).getPath();
        return new JSONObject().put("format",format).put("project",path.substring(path.indexOf('/',1)+1,path.indexOf("/-/issues/report"))).put("confidential",true);
    }
    private final CheckBox attach;
    private final Activity host;
    private final EditText title, body;
    private final TextView status;
    private final AlertDialog dialog;
    private String destination;
    private String operation, previous;
    private boolean sending;
    private Button submit, settingsLink, keepType, forgetType;

    public static void add(Activity host, PopupMenu menu) {
        menu.getMenu().add("Report an issue").setOnMenuItemClickListener(item -> { show(host); return true; });
    }

    public static Button menu(Activity host) {
        initialize(host);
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
        initialize(host);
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
        reason = new Spinner(context);
        reason.setContentDescription("What went wrong?");
        reason.setAdapter(new ArrayAdapter<String>(context,android.R.layout.simple_spinner_dropdown_item,
            new String[]{"Choose a problem","Wrong result","Nothing happened","Missing information","Too slow","Unexpected behavior","Other"}));
        form.addView(reason);
        body = field(form, "Details (optional)", 4000, true);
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
        telemetry=new Switch(context);
        telemetry.setText("Report telemetry");
        telemetry.setEnabled(false);
        telemetry.setTextColor(ink);
        telemetry.setMinHeight(pad*3);
        form.addView(telemetry);
        TextView explanation=new TextView(context);
        explanation.setText("Keep up to 100 recent action codes, results and time gaps in memory. Review the full report before sending. Turn off to clear activity.");
        explanation.setTextColor(muted);
        form.addView(explanation);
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
        TextView disclosure=new TextView(context);
        disclosure.setTextColor(ink);
        disclosure.setText("Automatic sharing is separate and starts off. Activity excludes typed text, keys and screen content. Server traces expire after 7 days.");
        options.addView(disclosure);
        attach=new CheckBox(context);
        attach.setText("Include the reviewed activity with this report");
        attach.setChecked(false);
        attach.setEnabled(false);
        attach.setTextColor(ink);
        TextView evidence=new TextView(context);
        evidence.setTextColor(muted);
        options.addView(evidence);
        options.addView(attach);
        telemetry.setOnCheckedChangeListener((v,on)->preference(on));
        Button retry=action(options,"Record one retry · 2 minutes",v -> begin("once"));
        Button share=action(options,"Share diagnostics · 30 minutes",v -> begin("shared"));
        Button stop=action(options,"Stop and clear activity",v -> {
            telemetry.setChecked(false);
            preview="";
            attach.setChecked(false);
            attach.setEnabled(false);
            evidence.setText("No recorded activity");
            settings.setText("Diagnostics  −");
        });
        settings.setOnClickListener(v -> {
            boolean open=options.getVisibility()!=View.VISIBLE;
            options.setVisibility(open ? View.VISIBLE : View.GONE);
            if (open) {
                if (!sending) capture();
                retry.setEnabled(destination!=null && telemetry.isChecked());
                share.setEnabled(destination!=null && telemetry.isChecked());
                String mode=recorder.current(now());
                evidence.setText((mode.isEmpty()?"Off":mode.equals("once")?"Retry only":mode.equals("report")?"Report only":"Sharing")+
                    " · "+(preview.isEmpty()?"No recorded activity":describe(preview)));
            }
            settings.setText(open ? "Diagnostics  −" : "Diagnostics  ＋");
        });
        if (recorder.active(now())) settings.setText("Diagnostics active · Review or stop");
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

        keepType=action(form,"Keep problem type for 30 min",v -> {
            if (sending || operation==null || !body.getText().toString().trim().isEmpty()
                || !title.getText().toString().trim().isEmpty() || attach.isChecked()
                || reason.getSelectedItemPosition()!=failedCategory) {
                status.setText("Retry the changed report first.");
                return;
            }
            if (RetryCategory.save(destination,failedCategory,operation,now())) {
                String savedId=operation;
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->RetryCategory.remove(savedId),1800000);
                dismissSaved();
                Toast.makeText(host,"Type kept in memory. Reopen Report an issue to retry.",Toast.LENGTH_LONG).show();
            }
        });
        keepType.setVisibility(View.GONE);
        forgetType=action(form,"Discard pending type",v -> {
            if (sending)return;
            RetryCategory.clear();
            reason.setSelection(0);
            forgetType.setVisibility(View.GONE);
            status.setText("Pending type cleared.");
        });
        forgetType.setVisibility(View.GONE);
        Button copy = submit = action(form,"Review report", v -> submitReport());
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
            if (!recordingRetry && "once".equals(recorder.current(now()))) stopSharing();
            preview="";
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

    private int failedCategory;
    private void dismissSaved() { dialog.dismiss(); }
    private String describe(String data) {
        StringBuilder out=new StringBuilder();
        try {
            org.json.JSONArray rows=new JSONObject(data).getJSONArray("events");
            for (int i=0;i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i);
                out.append("\n").append(row.getString("action")).append(" · ").append(row.getString("step"))
                    .append(" · ").append(row.getString("outcome")).append(" +").append(row.getInt("ms")).append(" ms");
            }
        } catch(Exception ignored) { return "Unavailable"; }
        return out.toString();
    }
    private void begin(String mode) {
        if (sending || destination==null || !telemetry.isChecked()) return;
        new AlertDialog.Builder(host).setTitle("once".equals(mode)?"Record one retry?":"Share diagnostics?")
            .setMessage(("once".equals(mode)?"Repeat the action. Reopen Report an issue to review before sending. Nothing uploads automatically.":
            "Send coded activity automatically for up to 30 minutes. Reopen Diagnostics to stop.")+" Destination: "+Uri.parse(destination).getHost())
            .setNegativeButton("Cancel",null).setPositiveButton("Start",(d,w)-> {
                long token=recorder.start(mode,destination,now());
                if (token<0) return;
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(()->recorder.expire(token),"once".equals(mode)?120000:1800000);
                recordingRetry=true;
                dialog.dismiss();
                Toast.makeText(host,"Diagnostics active · Reopen Report an issue to stop",Toast.LENGTH_LONG).show();
            }).show();
    }

    private void submitReport() {
        if (sending || destination == null) return;
        if (!dialog.isShowing() || !dialog.getWindow().getDecorView().hasWindowFocus()) return;
        String detail = body.getText().toString().trim();
        if (detail.isEmpty() && reason.getSelectedItemPosition()==0) {
            body.setError("Describe what went wrong first.");
            body.requestFocus();
            return;
        }
        if (detail.isEmpty()) detail=reason.getSelectedItem().toString();
        String summary = title.getText().toString().trim();
        if (summary.isEmpty()) {
            String first = detail.split("[\r\n]",2)[0];
            summary = first.substring(0,first.offsetByCodePoints(0,Math.min(80,first.codePointCount(0,first.length()))));
        }
        try {
            String endpoint=endpoint(destination);
            JSONObject packet=packet(destination,"local.issue.v1").put("title",summary).put("body",detail);
            int selected=reason.getSelectedItemPosition();
            if (selected>0) packet.put("reason",new String[]{"","incorrect","unresponsive","missing","slow","unexpected","other"}[selected]);
            if (attach.isChecked()) {
                if (preview.isEmpty() || !recorder.matches(captured,destination,now())) {
                    status.setText("Activity changed. Review it again or uncheck the attachment.");
                    return;
                }
                packet.put("evidence",new JSONObject(preview));
            }
            String content = endpoint + packet.toString();
            boolean categoryOnly=selected>0 && body.getText().toString().trim().isEmpty()
                && title.getText().toString().trim().isEmpty() && !attach.isChecked();
            failedCategory=categoryOnly?selected:0;
            keepType.setVisibility(View.GONE);
            if (!content.equals(previous)) {
                operation = categoryOnly?RetryCategory.retry(destination,selected,now()):null;
                if (operation==null) operation=UUID.randomUUID().toString();
                previous = content;
            }
            String id = operation;
            String json = packet.put("operationId",id).toString();
            boolean included=attach.isChecked();
            TextView payload=new TextView(host);
            payload.setTextIsSelectable(true);
            payload.setTypeface(android.graphics.Typeface.MONOSPACE);
            payload.setTextSize(13);
            payload.setTextDirection(View.TEXT_DIRECTION_LTR);
            int pad=Math.round(18*host.getResources().getDisplayMetrics().density);
            payload.setPadding(pad,pad,pad,pad);
            payload.setText("POST "+endpoint+"\n\n"+(included?"Telemetry included":"No telemetry attached")+"\n\n"+packet.toString(2));
            ScrollView scroll=new ScrollView(host);
            scroll.addView(payload);
            new AlertDialog.Builder(host).setTitle("Review your report").setView(scroll)
                .setNegativeButton("Edit",null).setPositiveButton("Send report",(d,w)-> {
            if(sending || !dialog.isShowing() || (included && (!telemetry.isChecked() || !recorder.matches(captured,destination,now())))){
                status.setText("Activity expired. Review the report again.");return;
            }
            busy(true);
            status.setText("Submitting anonymously…");
            long reporting=recorder.submission(destination,now());
            IO.execute(() -> {
                boolean accepted = send(endpoint,json,id);
                recorder.receipt(reporting,accepted,now());
                if(accepted)RetryCategory.remove(id);
                host.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    busy(false);
                    if (accepted) {
                        dialog.dismiss();
                        Toast.makeText(host,"Report submitted",Toast.LENGTH_LONG).show();
                    } else {
                        status.setText("No confirmation. Check your connection and try again.");
                        if(categoryOnly){
                            keepType.setVisibility(View.VISIBLE);
                            status.setText("No confirmation. Retry now or keep the type in memory until the app stops or 30 minutes pass.");
                        }
                        submit.setText("Retry");
                    }
                });
            });
            }).show();
        } catch (Exception failure) {
            busy(false);
            status.setText("Check report settings and try again.");
        }
    }

    private void busy(boolean value) {
        sending = value;
        for (View field : new View[]{title,body,submit,settingsLink,reason}) field.setEnabled(!value);
        attach.setEnabled(!value && !preview.isEmpty());
        submit.setText(value ? "Submitting…" : "Review report");
    }

    static boolean send(String endpoint,String json,String id) { return send(endpoint,json,id,-1); }
    static boolean send(String endpoint, String json, String id,long token) {
        javax.net.ssl.HttpsURLConnection connection = null;
        try {
            connection = (javax.net.ssl.HttpsURLConnection)new java.net.URL(endpoint).openConnection();
            if (token>=0 && !recorder.register(token,connection)) return false;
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
                String text = buffer.toString("UTF-8");
                if (text.indexOf(0) >= 0) return false;
                org.json.JSONTokener reader = new org.json.JSONTokener(text);
                JSONObject receipt = new JSONObject(reader);
                if (reader.nextClean() != 0) return false;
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
        if (destination!=null && !destination.equals(value)) stopSharing();
        destination = validRoute(value) ? value : null;
        configuring=true;
        boolean enabled=host.getSharedPreferences("report-form",0).getBoolean(ENABLED,true);
        telemetry.setChecked(enabled);
        telemetry.setEnabled(true);
        configuring=false;
        synchronized(IssueReport.class){
            revision++;
            if (!enabled || !recorder.matches(recorder.version(),destination,now()))recorder.reports(enabled,destination,now());
        }
        capture();
        int pending=RetryCategory.read(destination,now());
        if(pending>0)attach.setChecked(false);
        keepType.setVisibility(View.GONE);
        previous=operation=null;
        reason.setSelection(pending);
        forgetType.setVisibility(pending==0?View.GONE:View.VISIBLE);
        setup.setText(destination == null ? "Set up reports" : "Change destination");
        copy.setEnabled(destination != null);
        copy.setText("Review report");
        status.setText(destination == null ? "Choose a destination to enable reports." :
            (pending>0?"Pending type · Review to retry · ":"Anonymous · Confidential · ") + Uri.parse(destination).getHost());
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

// Process memory only. One destination per consent. No free-form event attributes.
final class Diagnostics {
    private static final long RETRY = 120000, SESSION = 1800000;
    private static final int LIMIT = 100;
    private final java.util.ArrayDeque<JSONObject> recent = new java.util.ArrayDeque<>();
    private org.json.JSONArray pending = new org.json.JSONArray();
    private long expires, last, generation;
    private String mode, destination;
    private boolean scheduled;
    private javax.net.ssl.HttpsURLConnection flight;

    synchronized void stop() {
        generation++;
        expires = last = 0;
        recent.clear();
        pending = new org.json.JSONArray();
        mode = destination = null;
        scheduled = false;
        if (flight != null) flight.disconnect();
        flight = null;
    }
    synchronized long start(String kind, String route, long now) {
        stop();
        if (!("shared".equals(kind) || "once".equals(kind)) || !IssueReport.validRoute(route)) return -1;
        mode = kind;
        destination = route;
        expires = now + ("once".equals(kind) ? RETRY : SESSION);
        return generation;
    }
    synchronized void reports(boolean enabled,String route,long now) {
        stop();
        if (!enabled || !IssueReport.validRoute(route)) return;
        mode="report";
        destination=route;
        expires=Long.MAX_VALUE;
    }
    synchronized boolean matches(long token,String route,long now) {
        return token==generation && active(now) && destination.equals(route);
    }
    synchronized long version() { return generation; }
    synchronized void expire(long token) { if (generation == token) stop(); }
    synchronized boolean active(long now) {
        if (mode != null && now >= expires) stop();
        return mode != null;
    }
    synchronized String current(long now) { return active(now) ? mode : ""; }
    synchronized long record(String code, long now) {
        if (!active(now) || code == null || !code.matches("A(0[1-9]|1[0-6])|E0[1-4]|[RLW]0[012]|[FDSUI][0-9]{2}")) return -1;
        String action = "ui.control.activate", step = "input", outcome = "unknown";
        switch(code) {
        case "R00": case "R01": case "R02":
        case "L00": case "L01": case "L02":
        case "W00": case "W01": case "W02":
            action=code.startsWith("R")?"ui.report.submit":code.startsWith("L")?"ui.list.load":"ui.data.write";
            if (!code.endsWith("0")) {
                step=code.startsWith("R")?"service":"data";
                outcome=code.endsWith("1")?"ok":"failed";
            }
            break;
        case "A02": action = "ui.navigation.change"; break;
        case "A13": action = "ui.service.request"; break;
        case "E01": case "E02": step = "ui"; outcome = "failed"; break;
        case "E03": case "E04": action = "ui.service.request"; step = "service"; outcome = "failed"; break;
        default:
            if (code.charAt(0) != 'A') {
                action = "budget.plan.save";
                switch (code.charAt(0)) {
                case 'S': step="service"; break;
                case 'D': step="data"; break;
                case 'U': step="ui"; break;
                case 'F': step="system"; break;
                default: step="input";
                }
                switch (code.substring(1)) {
                case "00": break;
                case "01": outcome="ok"; break;
                case "02": outcome="failed"; break;
                case "03": outcome="blocked"; break;
                case "04": outcome="timeout"; break;
                case "05": outcome="cancelled"; break;
                default: return -1;
                }
            }
        }
        try {
            JSONObject event = new JSONObject().put("action",action).put("step",step)
                .put("outcome",outcome).put("ms",last == 0 ? 0 : Math.min(60000,Math.max(0,now-last)));
            last=now;
            if (recent.size() == LIMIT) recent.removeFirst();
            recent.addLast(event);
            if ("shared".equals(mode) && pending.length()<LIMIT) {
                pending.put(event);
                if (!scheduled) { scheduled=true; return generation; }
            }
        } catch(Exception ignored) { stop(); }
        return -1;
    }
    synchronized long submission(String route,long now) {
        if (!active(now) || !"shared".equals(mode) || !destination.equals(route))return -1;
        IssueReport.trace("R00");
        return generation;
    }
    synchronized void receipt(long token,boolean accepted,long now) {
        if(token==generation && active(now))IssueReport.trace(accepted?"R01":"R02");
    }
    synchronized String snapshot(String route,long now) {
        if (!active(now) || !destination.equals(route) || recent.isEmpty()) return "";
        try { return new JSONObject().put("mode","report".equals(mode)?"once":mode).put("events",new org.json.JSONArray(recent)).toString(); }
        catch(Exception ignored) { return ""; }
    }
    synchronized boolean register(long token, javax.net.ssl.HttpsURLConnection connection) {
        if (token != generation || !active(IssueReport.now())) return false;
        flight=connection;
        return true;
    }
    void flush(long token) {
        String route;
        org.json.JSONArray batch;
        synchronized(this) {
            if (generation != token || !active(IssueReport.now()) || !"shared".equals(mode)) return;
            route=destination;
            batch=pending;
            pending=new org.json.JSONArray();
            scheduled=false;
        }
        try {
            String id=UUID.randomUUID().toString();
            JSONObject evidence=new JSONObject().put("mode","shared").put("events",batch);
            JSONObject packet=IssueReport.packet(route,"local.telemetry.v1").put("operationId",id).put("evidence",evidence);
            IssueReport.send(IssueReport.endpoint(route),packet.toString(),id,token);
        } catch(Exception ignored) { /* Never persist diagnostics on failure. */ }
        finally { synchronized(this) { if (token == generation) flight=null; } }
    }
}

// Only the selected category survives closing the dialog. Never store entered text or traces.
final class RetryCategory {
    private static String route, id;
    private static int selected;
    private static long expires;
    static synchronized void clear() { route=id=null; selected=0; expires=0; }
    static synchronized boolean save(String destination, int reason, String operation, long now) {
        if (!IssueReport.validRoute(destination) || reason<1 || reason>6 || operation==null ||
            !operation.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")) return false;
        route=destination; selected=reason; id=operation; expires=now+1800000;
        return true;
    }
    static synchronized int read(String destination,long now) {
        if (now>=expires || route==null || !route.equals(destination)) clear();
        return selected;
    }
    static synchronized String retry(String destination,int reason,long now) {
        return reason>0 && read(destination,now)==reason?id:null;
    }
    static synchronized void remove(String operation) { if(operation!=null && operation.equals(id))clear(); }
}
