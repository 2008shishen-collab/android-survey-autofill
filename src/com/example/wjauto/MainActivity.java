package com.example.wjauto;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 全屏问卷容器：打开即扫码，识别后自动载入问卷并注入脚本。
 * 隐藏菜单：长按左上角 56dp 区域打开。
 */
public class MainActivity extends Activity {

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36 "
                    + "MicroMessenger/8.0.40 NetType/WIFI Language/zh_CN";

    private WebView web;
    private final StringBuilder logBuf = new StringBuilder();
    private String jsCache, kbCache;
    private SharedPreferences sp;
    private boolean noSubmit, testStrict, badKey;
    private long lastToast;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        sp = getSharedPreferences("cfg", MODE_PRIVATE);
        Intent it = getIntent();
        noSubmit = it != null && it.getBooleanExtra("nosubmit", false);
        testStrict = it != null && it.getBooleanExtra("strict", false);
        badKey = it != null && it.getBooleanExtra("badkey", false);

        buildUi();
        prepareKb();

        String incoming = firstUrl(it);
        if (incoming != null) load(incoming);
        else if (saved == null) startScanner();
    }

    @Override
    protected void onNewIntent(Intent it) {
        super.onNewIntent(it);
        String u = firstUrl(it);
        if (u != null) load(u);
    }

    private String firstUrl(Intent it) {
        if (it == null) return null;
        Uri d = it.getData();
        if (Intent.ACTION_VIEW.equals(it.getAction()) && d != null) return d.toString();
        if (Intent.ACTION_SEND.equals(it.getAction())) {
            Uri img = it.getParcelableExtra(Intent.EXTRA_STREAM);
            if (img != null) {
                String qr = Qr.fromUri(this, img);
                if (qr != null) return resolve(qr);
            }
            String txt = it.getStringExtra(Intent.EXTRA_TEXT);
            if (txt != null) return resolve(txt);
        }
        return null;
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUserAgentString(UA);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                log("页面就绪 " + url);
                v.postDelayed(MainActivity.this::inject, 1200);
            }
        });
        web.addJavascriptInterface(new Bridge(), "WJAuto");
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        // 隐藏入口：左上角透明 56dp 区域，长按打开菜单
        View hot = new View(this);
        hot.setBackgroundColor(Color.TRANSPARENT);
        int sz = dp(56);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(sz, sz);
        hp.gravity = Gravity.TOP | Gravity.START;
        hot.setOnLongClickListener(v -> { menu(); return true; });
        root.addView(hot, hp);

        setContentView(root);
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void startScanner() {
        startActivityForResult(new Intent(this, QrScanActivity.class), 11);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 11) {
            if (res == RESULT_OK && data != null && data.getStringExtra("qr") != null) {
                String u = resolve(data.getStringExtra("qr"));
                log("扫到 " + u);
                load(u);
            } else {
                startScanner();
            }
        } else if (req == 12 && res == RESULT_OK && data != null && data.getData() != null) {
            String qr = Qr.fromUri(this, data.getData());
            if (qr != null) load(resolve(qr));
            else toast("图片里未识别到二维码");
        }
    }

    private String resolve(String raw) {
        String t = raw == null ? "" : raw.trim();
        int i = t.indexOf("http");
        if (i >= 0) {
            String u = t.substring(i);
            int j = u.indexOf(' ');
            return j > 0 ? u.substring(0, j) : u;
        }
        if (t.matches("[A-Za-z0-9]{4,12}")) return "https://ks.wjx.com/vm/" + t + ".aspx";
        return t;
    }

    private void load(String url) {
        sp.edit().putString("lastUrl", url).apply();
        log("载入 " + url);
        web.loadUrl(url);
    }

    private void inject() {
        if (jsCache == null) jsCache = readAsset("answer.js");
        if (jsCache == null) { log("缺少 answer.js"); return; }
        web.evaluateJavascript("window.__wjCfg=" + cfgJson() + ";window.__wjKb=" + kbJson() + ";", null);
        web.evaluateJavascript(jsCache, null);
    }

    private String cfgJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("name", sp.getString("name", ""));
            obj.put("strict", sp.getBoolean("strict", false) || testStrict);
            obj.put("noSubmit", noSubmit);
            obj.put("minMinutes", sp.getInt("minMinutes", 5));
            obj.put("autoSubmit", sp.getBoolean("autoSubmit", false));
            return obj.toString();
        } catch (Exception e) {
            return "{\"name\":\"\",\"strict\":false,\"noSubmit\":false,\"minMinutes\":5,\"autoSubmit\":false}";
        }
    }

    private String kbJson() {
        if (kbCache == null) {
            File f = new File(getExternalFilesDir(null), "kb.json");
            try { kbCache = readFile(f); } catch (Exception ignored) {}
            if (kbCache == null || kbCache.trim().isEmpty()) kbCache = readAsset("kb.json");
            if (kbCache == null || kbCache.trim().isEmpty()) kbCache = "[]";
        }
        return kbCache;
    }

    private void prepareKb() {
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) return;
            File f = new File(dir, "kb.json");
            if (!f.exists()) {
                String a = readAsset("kb.json");
                if (a != null) {
                    FileOutputStream fo = new FileOutputStream(f);
                    fo.write(a.getBytes(StandardCharsets.UTF_8));
                    fo.close();
                }
            }
        } catch (Exception ignored) {}
    }

    private String readAsset(String n) {
        try {
            InputStream in = getAssets().open(n);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int k;
            while ((k = in.read(b)) > 0) bo.write(b, 0, k);
            in.close();
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) { return null; }
    }

    private String readFile(File f) throws Exception {
        if (!f.exists()) return null;
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int k;
        while ((k = in.read(b)) > 0) bo.write(b, 0, k);
        in.close();
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private void log(String s) {
        logBuf.append(s).append('\n');
        if (logBuf.length() > 20000) logBuf.delete(0, logBuf.length() - 20000);
    }

    private void toast(String s) {
        long now = System.currentTimeMillis();
        if (now - lastToast < 1500) return;
        lastToast = now;
        runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());
    }

    private void menu() {
        String[] items = {"重新执行", "设置", "答案库", "二维码图片", "输入链接", "查看日志", "关闭"};
        new AlertDialog.Builder(this)
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0: inject(); break;
                        case 1: settings(); break;
                        case 2: editKb(); break;
                        case 3: startActivityForResult(new Intent(Intent.ACTION_PICK).setType("image/*"), 12); break;
                        case 4: openUrlDialog(); break;
                        case 5: showLog(); break;
                        default: break;
                    }
                }).show();
    }

    private void openUrlDialog() {
        EditText ed = new EditText(this);
        ed.setHint("粘贴任意 H5 问卷链接（或问卷星活动 ID）");
        ed.setText(sp.getString("lastUrl", ""));
        new AlertDialog.Builder(this).setTitle("打开问卷链接").setView(ed)
                .setPositiveButton("载入", (d, w) -> {
                    String u = resolve(ed.getText().toString());
                    if (!u.isEmpty()) load(u);
                })
                .setNegativeButton("取消", null).show();
    }

    private void showLog() {
        TextView tv = new TextView(this);
        tv.setText(logBuf.toString());
        tv.setTextSize(10);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(8), dp(8), dp(8), dp(8));
        ScrollView sc = new ScrollView(this);
        sc.addView(tv);
        new AlertDialog.Builder(this).setTitle("运行日志").setView(sc)
                .setPositiveButton("关闭", null).show();
    }

    private void settings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(8), dp(12), 0);

        box.addView(label("默认填报姓名（可选）"));
        EditText name = new EditText(this);
        name.setHint("留空则不自动填姓名");
        name.setText(sp.getString("name", ""));
        box.addView(name);

        box.addView(label("参考资料（可选：粘贴参考文档原文，辅助模型作答）"));
        EditText mat = new EditText(this);
        mat.setText(sp.getString("material", ""));
        mat.setMinLines(4);
        mat.setGravity(Gravity.TOP | Gravity.START);
        mat.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        mat.setTextSize(11);
        box.addView(mat, new LinearLayout.LayoutParams(-1, dp(140)));

        box.addView(label("最短作答时长（分钟）"));
        EditText minMin = new EditText(this);
        minMin.setText(String.valueOf(sp.getInt("minMinutes", 5)));
        minMin.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(minMin);

        android.widget.CheckBox auto = new android.widget.CheckBox(this);
        auto.setText("到点自动提交（不勾则由人工点击提交）");
        auto.setChecked(sp.getBoolean("autoSubmit", false));
        box.addView(auto);

        android.widget.CheckBox strict = new android.widget.CheckBox(this);
        strict.setText("严格模式：存在未确定题目时停止提交");
        strict.setChecked(sp.getBoolean("strict", false));
        box.addView(strict);

        box.addView(label("API Key（大模型兜底必填）"));
        EditText key = new EditText(this);
        key.setHint("sk-...");
        key.setText(sp.getString("apiKey", ""));
        key.setTextSize(11);
        box.addView(key);

        box.addView(label("API 接口地址（可选，默认 DeepSeek）"));
        EditText apiBase = new EditText(this);
        apiBase.setHint(Llm.DEFAULT_ENDPOINT);
        apiBase.setText(sp.getString("apiBase", ""));
        apiBase.setTextSize(11);
        box.addView(apiBase);

        box.addView(label("对话模型（可选，默认 deepseek-chat）"));
        EditText chatModel = new EditText(this);
        chatModel.setHint(Llm.DEFAULT_CHAT_MODEL);
        chatModel.setText(sp.getString("chatModel", ""));
        chatModel.setTextSize(11);
        box.addView(chatModel);

        box.addView(label("推理兜底模型（可选，默认 deepseek-reasoner）"));
        EditText reasonerModel = new EditText(this);
        reasonerModel.setHint(Llm.DEFAULT_REASONER_MODEL);
        reasonerModel.setText(sp.getString("reasonerModel", ""));
        reasonerModel.setTextSize(11);
        box.addView(reasonerModel);

        ScrollView sc = new ScrollView(this);
        sc.addView(box);
        new AlertDialog.Builder(this).setTitle("设置").setView(sc)
                .setPositiveButton("保存", (d, w) -> {
                    sp.edit().putString("name", name.getText().toString().trim())
                            .putString("material", mat.getText().toString())
                            .putString("apiKey", key.getText().toString().trim())
                            .putString("apiBase", apiBase.getText().toString().trim())
                            .putString("chatModel", chatModel.getText().toString().trim())
                            .putString("reasonerModel", reasonerModel.getText().toString().trim())
                            .putInt("minMinutes", Math.max(1, parseInt(minMin.getText().toString(), 5)))
                            .putBoolean("autoSubmit", auto.isChecked())
                            .putBoolean("strict", strict.isChecked()).apply();
                    toast("已保存");
                })
                .setNegativeButton("取消", null).show();
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    private int parseInt(String v, int def) {
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    private void editKb() {
        File f = new File(getExternalFilesDir(null), "kb.json");
        String cur = "";
        try { cur = readFile(f); } catch (Exception ignored) {}
        if (cur == null) cur = kbJson();
        EditText ed = new EditText(this);
        ed.setText(cur);
        ed.setTextSize(10);
        ed.setTypeface(Typeface.MONOSPACE);
        ed.setGravity(Gravity.TOP | Gravity.START);
        ScrollView sc = new ScrollView(this);
        sc.addView(ed);
        new AlertDialog.Builder(this).setTitle("答案库 (JSON)").setView(sc)
                .setPositiveButton("保存", (d, w) -> {
                    try {
                        FileOutputStream fo = new FileOutputStream(f);
                        fo.write(ed.getText().toString().getBytes(StandardCharsets.UTF_8));
                        fo.close();
                        kbCache = null;
                        toast("已保存");
                    } catch (Exception e) { toast("保存失败"); }
                })
                .setNegativeButton("取消", null).show();
    }

    public class Bridge {
        @JavascriptInterface
        public void log(String s) { MainActivity.this.log(String.valueOf(s)); }

        @JavascriptInterface
        public void status(String s) {
            String t = String.valueOf(s);
            MainActivity.this.log("[状态] " + t);
            if (t.startsWith("完成") || t.contains("已填完")) toast(t);
        }

        @JavascriptInterface
        public void mergeKb(String json) {
            try {
                org.json.JSONArray arr = new org.json.JSONArray(json);
                File f = new File(getExternalFilesDir(null), "kb.json");
                String cur = readFile(f);
                org.json.JSONArray kb = (cur == null || cur.trim().isEmpty())
                        ? new org.json.JSONArray() : new org.json.JSONArray(cur);
                java.util.Set<String> have = new java.util.HashSet<>();
                for (int i = 0; i < kb.length(); i++) have.add(kb.getJSONObject(i).optString("kw", ""));
                int added = 0;
                for (int i = 0; i < arr.length(); i++) {
                    String stem = arr.getJSONObject(i).optString("stem", "").replaceAll("\\s+", "");
                    String ans = arr.getJSONObject(i).optString("ans", "");
                    if (stem.length() < 6 || ans.isEmpty()) continue;
                    String kw = stem.substring(0, Math.min(14, stem.length()))
                            .replaceAll("([\\\\.\\[\\]{}()*+?^$|])", "\\\\$1");
                    if (have.contains(kw)) continue;
                    kb.put(new org.json.JSONObject().put("kw", kw).put("ans", ans));
                    have.add(kw);
                    added++;
                }
                if (added > 0) {
                    FileOutputStream fo = new FileOutputStream(f);
                    fo.write(kb.toString(2).getBytes(StandardCharsets.UTF_8));
                    fo.close();
                    kbCache = null;
                }
                MainActivity.this.log("题库新增 " + added + " 条，共 " + kb.length() + " 条");
            } catch (Exception e) {
                MainActivity.this.log("写题库失败 " + e);
            }
        }

        @JavascriptInterface
        public String ask(String payload) {
            if (badKey) return "";
            if (Llm.key(MainActivity.this).isEmpty()) {
                MainActivity.this.log("未配置 API Key，跳过大模型兜底（长按左上角 -> 设置填写）");
                return "";
            }
            String mat = sp.getString("material", "");
            if (mat != null && !mat.trim().isEmpty()) {
                try {
                    JSONObject p = new JSONObject(payload);
                    p.put("q", p.optString("q", "") + "\n参考资料：" + mat.substring(0, Math.min(2500, mat.length())));
                    payload = p.toString();
                } catch (Exception ignored) {}
            }
            return Llm.answer(MainActivity.this, payload);
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
