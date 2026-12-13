package com.harumal.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_FILE = 11;
    private static final int REQ_NOTI = 12;
    private static final int REQ_MIC = 13;
    private static final String START_URL = "https://appassets.androidplatform.net/assets/index.html";

    private WebView web;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private ValueCallback<Uri[]> fileCallback;
    private SpeechRecognizer recognizer;
    private String pendingLang;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Reminders.ensureChannel(this);
        askNotificationPermission();

        tts = new TextToSpeech(this, status -> ttsReady = (status == TextToSpeech.SUCCESS));

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if ("appassets.androidplatform.net".equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(Intent.createChooser(i, "백업 파일 고르기"), REQ_FILE);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
            }
        });

        web.addJavascriptInterface(new Bridge(), "HarumalAndroid");
        setContentView(web);
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl(START_URL);
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTI);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Reminders.reschedule(getApplicationContext());
        if (web != null) web.evaluateJavascript("window.__hmResume&&window.__hmResume()", null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCallback = null;
        }
    }

    // ---------- 말하기 코칭: 음성 인식 ----------
    private void hear(String type, String text) {
        final String js = "window.__hmListen&&window.__hmListen(" + JSONObject.quote(type) + "," + JSONObject.quote(text == null ? "" : text) + ")";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    private void startListening(String lang) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingLang = lang;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        try {
            if (tts != null) tts.stop();
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
                recognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle b) { hear("ready", ""); }
                    @Override public void onBeginningOfSpeech() { }
                    @Override public void onRmsChanged(float v) { }
                    @Override public void onBufferReceived(byte[] bytes) { }
                    @Override public void onEndOfSpeech() { hear("end", ""); }
                    @Override public void onError(int code) { hear("error", String.valueOf(code)); }
                    @Override public void onResults(Bundle b) {
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        hear("final", r != null && !r.isEmpty() ? r.get(0) : "");
                    }
                    @Override public void onPartialResults(Bundle b) {
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (r != null && !r.isEmpty()) hear("partial", r.get(0));
                    }
                    @Override public void onEvent(int t, Bundle b) { }
                });
            }
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang == null ? "en-US" : lang);
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500);
            recognizer.startListening(i);
        } catch (Exception e) {
            hear("error", "start");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_MIC) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED && pendingLang != null) {
                String l = pendingLang;
                pendingLang = null;
                startListening(l);
            } else {
                pendingLang = null;
                hear("denied", "");
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        // 레슨이나 다른 화면에서는 홈으로, 홈에서는 앱 종료
        web.evaluateJavascript(
                "(function(){var m=document.querySelector('.modal');if(m){m.remove();return 'h'}" +
                "if(document.querySelector('.lz')||document.querySelector('.vb')||document.querySelector('.res')){" +
                "var b=document.querySelector('[data-act=quit]')||document.querySelector('[data-act=home]');if(b){b.click();return 'h'}}return 'x'})()",
                v -> { if (v == null || v.contains("x")) MainActivity.super.onBackPressed(); });
    }

    @Override
    protected void onDestroy() {
        if (tts != null) { tts.stop(); tts.shutdown(); }
        if (recognizer != null) { try { recognizer.destroy(); } catch (Exception ignored) { } }
        super.onDestroy();
    }

    private class Bridge {
        @JavascriptInterface
        public void speak(String text, String lang, float rate) {
            if (tts == null || !ttsReady || text == null) return;
            try {
                tts.setLanguage(Locale.forLanguageTag(lang == null ? "ko-KR" : lang));
                tts.setSpeechRate(rate <= 0 ? 0.9f : rate);
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "harumal");
            } catch (Exception ignored) { }
        }

        /** 느리게 듣기: 조각(단어)마다 끊어서, 사이에 쉬는 시간을 넣어 읽어요. */
        @JavascriptInterface
        public void speakSlow(String parts, String lang, float rate, int gapMs) {
            if (tts == null || !ttsReady || parts == null) return;
            try {
                tts.setLanguage(Locale.forLanguageTag(lang == null ? "ko-KR" : lang));
                tts.setSpeechRate(rate <= 0 ? 0.5f : rate);
                String[] ps = parts.split("\n");
                boolean first = true;
                for (String p : ps) {
                    if (p.trim().isEmpty()) continue;
                    if (!first) tts.playSilentUtterance(Math.max(0, gapMs), TextToSpeech.QUEUE_ADD, null);
                    tts.speak(p, first ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, "harumal-s");
                    first = false;
                }
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public boolean canListen() {
            return SpeechRecognizer.isRecognitionAvailable(MainActivity.this);
        }

        @JavascriptInterface
        public void listen(String lang) {
            runOnUiThread(() -> startListening(lang));
        }

        @JavascriptInterface
        public void stopListen() {
            runOnUiThread(() -> { if (recognizer != null) { try { recognizer.stopListening(); } catch (Exception ignored) { } } });
        }

        @JavascriptInterface
        public void studied(int streak, int dueSoon) {
            Reminders.onStudied(getApplicationContext(), streak, dueSoon);
        }

        @JavascriptInterface
        public void share(String text) {
            runOnUiThread(() -> {
                try {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "백업 코드 보내기"));
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public String version() {
            return BuildConfig.VERSION_NAME;
        }

        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null || !url.startsWith("https://github.com/daitday/harumal-app/")) return;
            runOnUiThread(() -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void testNotify() {
            Reminders.scheduleTest(getApplicationContext());
        }

        @JavascriptInterface
        public String getReminder() {
            return Reminders.cfgJson(getApplicationContext());
        }

        @JavascriptInterface
        public String setReminder(String json) {
            return Reminders.saveCfg(getApplicationContext(), json);
        }

        @JavascriptInterface
        public boolean notiOk() {
            return Reminders.notiOk(getApplicationContext());
        }

        @JavascriptInterface
        public boolean exactOk() {
            return Reminders.exactOk(getApplicationContext());
        }

        @JavascriptInterface
        public void openNotiSettings() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                    startActivity(i);
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void openExactSettings() {
            if (Build.VERSION.SDK_INT < 31) return;
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) { }
            });
        }
    }
}
