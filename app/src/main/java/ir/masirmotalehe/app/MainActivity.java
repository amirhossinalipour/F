package ir.masirmotalehe.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.util.Base64;

import androidx.webkit.ServiceWorkerClientCompat;
import androidx.webkit.ServiceWorkerControllerCompat;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQUEST_FILE_CHOOSER = 4101;
    private static final int REQUEST_SAVE_DOCUMENT = 4102;
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String FOCUS_PREFS = "masir_focus_guard";
    private static final String PREF_ACTIVE = "active";
    private static final String PREF_ALLOWED = "allowed_packages";

    private WebView webView;
    private final ExecutorService focusAppsExecutor=Executors.newSingleThreadExecutor();
    private volatile String focusAppsJsonCache;
    private ValueCallback<Uri[]> filePathCallback;
    private PendingSave pendingSave;
    private WebViewAssetLoader assetLoader;

    private static final class PendingSave {
        final String filename, content, mimeType;
        PendingSave(String filename, String content, String mimeType) {
            this.filename = filename; this.content = content; this.mimeType = mimeType;
        }
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureSystemBars();
        assetLoader = new WebViewAssetLoader.Builder().setDomain(APP_HOST)
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        configureServiceWorker();
        createWebView();
        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null)
            webView.loadUrl("https://" + APP_HOST + "/assets/index.html");
    }

    private void configureSystemBars() {
        Window w=getWindow();
        w.setStatusBarColor(android.graphics.Color.rgb(16,22,51));
        w.setNavigationBarColor(android.graphics.Color.rgb(16,22,51));
        w.getDecorView().setSystemUiVisibility(0);
        if (Build.VERSION.SDK_INT>=Build.VERSION_CODES.R) {
            w.setNavigationBarContrastEnforced(false); w.setStatusBarContrastEnforced(false);
        }
    }

    private void configureServiceWorker() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(new ServiceWorkerClientCompat() {
                @Override public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                    return assetLoader.shouldInterceptRequest(request.getUrl());
                }
            });
        }
    }

    private WebResourceResponse interceptAsset(Uri uri) {
        return assetLoader.shouldInterceptRequest(uri);
    }

    private void createWebView() {
        webView=new WebView(this);
        webView.setBackgroundColor(android.graphics.Color.rgb(16,22,51));
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings settings=webView.getSettings();
        // Keep native WebView rendering aligned with the responsive website viewport.
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setTextZoom(100);
        settings.setLayoutAlgorithm(WebSettings.LayoutAlgorithm.NORMAL);
        settings.setJavaScriptEnabled(true); settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true); settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true); settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false); settings.setDisplayZoomControls(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        webView.addJavascriptInterface(new NativeBridge(),"MasirAndroid");
        webView.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return interceptAsset(request.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri=request.getUrl();
                if (APP_HOST.equals(uri.getHost()) && "https".equalsIgnoreCase(uri.getScheme())) return false;
                String scheme=uri.getScheme()==null?"":uri.getScheme().toLowerCase();
                if ("https".equals(scheme)||"http".equals(scheme)||"mailto".equals(scheme)||"tel".equals(scheme)) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW,uri)); }
                    catch (ActivityNotFoundException ignored) { Toast.makeText(MainActivity.this,"برنامه‌ای برای بازکردن این پیوند پیدا نشد.",Toast.LENGTH_SHORT).show(); }
                }
                return true;
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if(filePathCallback!=null) filePathCallback.onReceiveValue(null);
                filePathCallback=callback;
                try { startActivityForResult(params.createIntent(),REQUEST_FILE_CHOOSER); return true; }
                catch(ActivityNotFoundException e) { filePathCallback=null; Toast.makeText(MainActivity.this,"انتخاب فایل در این دستگاه در دسترس نیست.",Toast.LENGTH_LONG).show(); return false; }
            }
            @Override public boolean onJsAlert(WebView view,String url,String message,android.webkit.JsResult result) {
                new AlertDialog.Builder(MainActivity.this).setMessage(message).setPositiveButton("باشه",(d,w)->result.confirm()).setOnCancelListener(d->result.cancel()).show(); return true;
            }
            @Override public boolean onJsConfirm(WebView view,String url,String message,android.webkit.JsResult result) {
                new AlertDialog.Builder(MainActivity.this).setMessage(message).setPositiveButton("تأیید",(d,w)->result.confirm()).setNegativeButton("انصراف",(d,w)->result.cancel()).setOnCancelListener(d->result.cancel()).show(); return true;
            }
        });
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R) webView.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom); return insets;
        }); else webView.setFitsSystemWindows(true);
        setContentView(webView);
    }

    private SharedPreferences focusPrefs() { return getSharedPreferences(FOCUS_PREFS,MODE_PRIVATE); }

    private String iconDataUri(Drawable drawable) {
        try {
            int size=48; Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(bitmap); drawable.setBounds(0,0,size,size); drawable.draw(canvas);
            ByteArrayOutputStream out=new ByteArrayOutputStream(); bitmap.compress(Bitmap.CompressFormat.PNG,90,out);
            bitmap.recycle(); return "data:image/png;base64,"+Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP);
        } catch(Exception e) { return ""; }
    }

    private List<ResolveInfo> launchableActivities() {
        Intent intent=new Intent(Intent.ACTION_MAIN); intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list=getPackageManager().queryIntentActivities(intent,0);
        Map<String,ResolveInfo> unique=new LinkedHashMap<>();
        for(ResolveInfo info:list) if(info.activityInfo!=null && !getPackageName().equals(info.activityInfo.packageName))
            unique.put(info.activityInfo.packageName,info);
        List<ResolveInfo> result=new ArrayList<>(unique.values());
        Collections.sort(result,Comparator.comparing(x->String.valueOf(x.loadLabel(getPackageManager())).toLowerCase()));
        return result;
    }

    /**
     * Returns only installed apps that have a real launcher entry and a declared icon.
     * This intentionally excludes background-only packages and apps without a launcher icon.
     */
    private List<ResolveInfo> focusLaunchableActivities() {
        PackageManager pm=getPackageManager();
        Intent intent=new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved=pm.queryIntentActivities(intent,0);
        Map<String,ResolveInfo> unique=new LinkedHashMap<>();
        for(ResolveInfo info:resolved) {
            if(info==null || info.activityInfo==null) continue;
            String pkg=info.activityInfo.packageName;
            if(pkg==null || pkg.isEmpty() || getPackageName().equals(pkg)) continue;

            // ResolveInfo#getIconResource returns 0 when neither the launcher activity
            // nor its application declares an icon. Do not list the generic fallback icon.
            if(info.getIconResource()==0) continue;
            try {
                Drawable icon=info.loadIcon(pm);
                if(icon==null) continue;
            } catch(Exception ignored) {
                continue;
            }
            unique.putIfAbsent(pkg,info);
        }
        List<ResolveInfo> result=new ArrayList<>(unique.values());
        Collections.sort(result,Comparator.comparing(x->String.valueOf(x.loadLabel(pm)).toLowerCase()));
        return result;
    }

    private boolean isEssentialHandler(String pkg,Intent intent) {
        ResolveInfo info=getPackageManager().resolveActivity(intent,PackageManager.MATCH_DEFAULT_ONLY);
        return info!=null && info.activityInfo!=null && pkg.equals(info.activityInfo.packageName);
    }

    private boolean isEssentialPackage(String pkg) {
        if(pkg==null || pkg.equals("android") || pkg.equals("com.android.systemui") || pkg.equals(getPackageName())) return true;
        Intent home=new Intent(Intent.ACTION_MAIN); home.addCategory(Intent.CATEGORY_HOME);
        Intent dial=new Intent(Intent.ACTION_DIAL);
        Intent sms=new Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:"));
        Intent camera=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        Intent alarms=new Intent("android.intent.action.SHOW_ALARMS");
        Intent settings=new Intent(Settings.ACTION_SETTINGS);
        String defaultIme=Settings.Secure.getString(getContentResolver(),Settings.Secure.DEFAULT_INPUT_METHOD);
        ComponentName ime=defaultIme==null?null:ComponentName.unflattenFromString(defaultIme);
        return (ime!=null && pkg.equals(ime.getPackageName())) ||
                isEssentialHandler(pkg,home)||isEssentialHandler(pkg,dial)||isEssentialHandler(pkg,sms)||
                isEssentialHandler(pkg,camera)||isEssentialHandler(pkg,alarms)||isEssentialHandler(pkg,settings);
    }

    private final class NativeBridge {
        @JavascriptInterface public boolean isFocusModeSupported() { return true; }

        @JavascriptInterface public String getLaunchableAppsJson() {
            // Compatibility API: never enumerate packages or encode icons on the UI thread.
            String cached=focusAppsJsonCache;
            return cached==null?"[]":cached;
        }

        @JavascriptInterface public void requestLaunchableApps() {
            String cached=focusAppsJsonCache;
            if(cached!=null) { deliverFocusApps(cached); return; }
            focusAppsExecutor.execute(() -> {
                String result=buildLaunchableAppsJson();
                focusAppsJsonCache=result;
                deliverFocusApps(result);
            });
        }

        private String buildLaunchableAppsJson() {
            JSONArray array=new JSONArray();
            PackageManager pm=getPackageManager();
            for(ResolveInfo info:focusLaunchableActivities()) {
                try {
                    ActivityInfo activity=info.activityInfo;
                    ApplicationInfo app=activity.applicationInfo;
                    Drawable appIcon=info.loadIcon(pm);
                    JSONObject item=new JSONObject();
                    item.put("packageName",activity.packageName);
                    item.put("label",String.valueOf(info.loadLabel(pm)));
                    item.put("iconDataUri",iconDataUri(appIcon));
                    item.put("isSystemApp",app!=null && (app.flags & ApplicationInfo.FLAG_SYSTEM)!=0);
                    array.put(item);
                } catch(Exception ignored) { }
            }
            return array.toString();
        }

        private void deliverFocusApps(String json) {
            runOnUiThread(() -> {
                if(webView==null || isFinishing()) return;
                webView.evaluateJavascript("window.onMasirFocusAppsLoaded && window.onMasirFocusAppsLoaded("+JSONObject.quote(json)+")",null);
            });
        }

        @JavascriptInterface public boolean isFocusAccessibilityEnabled() {
            String enabled=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if(enabled==null) return false;
            ComponentName component=new ComponentName(MainActivity.this,FocusGuardService.class);
            String wanted=component.flattenToString();
            for(String part:enabled.split(":")) if(wanted.equalsIgnoreCase(part)) return true;
            return false;
        }

        @JavascriptInterface public void openFocusAccessibilitySettings() {
            runOnUiThread(()->openAccessibilitySettingsPage());
        }

        @JavascriptInterface public void requestFocusAccessibilityActivation() {
            runOnUiThread(()->{
                if(isFocusAccessibilityEnabled()){
                    Toast.makeText(MainActivity.this,"دسترسی نگهبان تمرکز از قبل فعال است.",Toast.LENGTH_SHORT).show();
                    MainActivity.this.notifyWebFocusAccessibilityChanged();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle("فعال‌سازی نگهبان تمرکز")
                    .setMessage("برای تشخیص برنامه‌ای که در زمان مطالعه باز می‌شود، اندروید این دسترسی را لازم می‌داند. مسیر مطالعه فقط نام برنامهٔ فعال را دریافت می‌کند و محتوای صفحه، پیام‌ها یا نوشته‌های برنامه‌ها را نمی‌خواند. فعال‌سازی اختیاری است و هر زمان می‌توانی آن را از تنظیمات اندروید خاموش کنی.")
                    .setPositiveButton("رفتن به تنظیمات",(dialog,which)->openAccessibilitySettingsPage())
                    .setNegativeButton("فعلاً نه",(dialog,which)->dialog.dismiss())
                    .show();
            });
        }

        private void openAccessibilitySettingsPage() {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch(ActivityNotFoundException e) { Toast.makeText(MainActivity.this,"تنظیمات دسترس‌پذیری در دسترس نیست.",Toast.LENGTH_LONG).show(); }
        }

        @JavascriptInterface public boolean startFocusGuard(String packagesJson) {
            return startFocusGuard(packagesJson,45L*60L*1000L,"مطالعه");
        }

        @JavascriptInterface public boolean startFocusGuard(String packagesJson,long durationMs,String subject) {
            if(!isFocusAccessibilityEnabled() || durationMs<300000L || durationMs>10800000L) return false;
            try {
                JSONArray requested=new JSONArray(packagesJson);
                String cached=focusAppsJsonCache;
                if(cached==null) return false;
                JSONArray available=new JSONArray(cached);
                Set<String> installed=new java.util.HashSet<>();
                for(int i=0;i<available.length();i++) {
                    String pkg=available.optJSONObject(i)==null?"":available.optJSONObject(i).optString("packageName","");
                    if(!pkg.isEmpty()) installed.add(pkg);
                }
                java.util.HashSet<String> allowed=new java.util.HashSet<>();
                for(int i=0;i<requested.length();i++) {
                    String pkg=requested.optString(i,"");
                    if(pkg.matches("[A-Za-z0-9._]+") && installed.contains(pkg) && !isEssentialPackage(pkg)) allowed.add(pkg);
                }
                // An empty allowlist is valid: every user app will require a temporary exception.
                focusPrefs().edit().putStringSet(PREF_ALLOWED,allowed).putBoolean(PREF_ACTIVE,true)
                    .putLong("session_remaining_ms",durationMs).putLong("session_updated_at",System.currentTimeMillis())
                    .putBoolean("session_paused",false).putString("app_attempts_json","{}")
                    .remove("temporary_access_json").remove("temporary_package").remove("temporary_until")
                    .putString("focus_subject",subject==null?"مطالعه":subject).apply();
                return true;
            } catch(Exception e) { return false; }
        }

         @JavascriptInterface public void configureFocusSession(long durationMs,String subject) { if(durationMs<300000L || durationMs>10800000L)return; focusPrefs().edit().putLong("session_remaining_ms",durationMs).putLong("session_updated_at",System.currentTimeMillis()).putBoolean("session_paused",false).putString("app_attempts_json","{}").putString("focus_subject",subject==null?"مطالعه":subject).apply(); }

        @JavascriptInterface public void setFocusGuardPaused(boolean paused,long remainingMs) {
            if(remainingMs<0) remainingMs=0;
            focusPrefs().edit().putLong("session_remaining_ms",remainingMs)
                .putLong("session_updated_at",System.currentTimeMillis()).putBoolean("session_paused",paused).apply();
        }

        @JavascriptInterface public void stopFocusGuard() {
            focusPrefs().edit().putBoolean(PREF_ACTIVE,false).remove(PREF_ALLOWED)
                .remove("temporary_access_json").remove("temporary_package").remove("temporary_until").apply();
        }

        @JavascriptInterface public void setKeepScreenOn(final boolean enabled) {
            runOnUiThread(()->{ if(enabled)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); });
        }

        @JavascriptInterface public void printPage() {
            runOnUiThread(()->{
                PrintManager pm=(PrintManager)getSystemService(Context.PRINT_SERVICE);
                if(pm==null||webView==null) { Toast.makeText(MainActivity.this,"چاپ گزارش در این دستگاه در دسترس نیست.",Toast.LENGTH_LONG).show(); return; }
                String name=getString(R.string.app_name)+" - گزارش";
                PrintDocumentAdapter adapter=webView.createPrintDocumentAdapter(name);
                pm.print(name,adapter,new PrintAttributes.Builder().build());
            });
        }

        @JavascriptInterface public void saveTextFile(final String filename,final String content,final String mimeType) {
            runOnUiThread(()->{
                String safeName=filename==null||filename.trim().isEmpty()?"masir-motalehe-backup.json":filename.replaceAll("[\\\\/:*?\"<>|]","_");
                String safeMime=mimeType==null||mimeType.trim().isEmpty()?"application/octet-stream":mimeType;
                pendingSave=new PendingSave(safeName,content==null?"":content,safeMime);
                Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(safeMime); intent.putExtra(Intent.EXTRA_TITLE,safeName);
                try { startActivityForResult(intent,REQUEST_SAVE_DOCUMENT); }
                catch(ActivityNotFoundException e) { pendingSave=null; Toast.makeText(MainActivity.this,"ذخیره فایل در این دستگاه در دسترس نیست.",Toast.LENGTH_LONG).show(); }
            });
        }
    }

    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQUEST_FILE_CHOOSER) {
            if(filePathCallback!=null) { filePathCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode,data)); filePathCallback=null; }
            return;
        }
        if(requestCode==REQUEST_SAVE_DOCUMENT) {
            PendingSave save=pendingSave; pendingSave=null;
            if(resultCode!=RESULT_OK||data==null||data.getData()==null||save==null) return;
            try(OutputStream output=getContentResolver().openOutputStream(data.getData())) {
                if(output==null) throw new IllegalStateException("Output stream unavailable");
                output.write(save.content.getBytes(StandardCharsets.UTF_8)); output.flush();
                Toast.makeText(this,"فایل با موفقیت ذخیره شد.",Toast.LENGTH_LONG).show();
            } catch(Exception e) { Toast.makeText(this,"ذخیره فایل ناموفق بود؛ دوباره تلاش کن.",Toast.LENGTH_LONG).show(); }
        }
    }

    private void notifyWebFocusAccessibilityChanged() {
        if(webView==null || isFinishing())return;
        webView.post(()->{
            if(webView!=null)webView.evaluateJavascript(
                "window.onMasirFocusAccessibilityReturned && window.onMasirFocusAccessibilityReturned()",null);
        });
    }

    @Override protected void onResume() {
        super.onResume();
        // Re-check the system accessibility toggle as soon as the user returns
        // from Android Settings. Do not ask again if it is already enabled.
        notifyWebFocusAccessibilityChanged();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        if(webView!=null) webView.saveState(outState); super.onSaveInstanceState(outState);
    }

    @Override public void onBackPressed() {
        if(webView!=null&&webView.canGoBack()) { webView.goBack(); return; }
        new AlertDialog.Builder(this).setMessage("از مسیر مطالعه خارج می‌شوی؟")
                .setPositiveButton("خروج",(d,w)->finish()).setNegativeButton("ماندن",(d,w)->d.dismiss()).show();
    }

    @Override protected void onDestroy() {
        if(filePathCallback!=null) { filePathCallback.onReceiveValue(null); filePathCallback=null; }
        if(webView!=null) { webView.destroy(); webView=null; }
        focusAppsExecutor.shutdownNow();
        super.onDestroy();
    }
}