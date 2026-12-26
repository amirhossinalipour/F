package ir.masirmotalehe.app;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

import java.util.Set;

public class FocusGuardService extends AccessibilityService {
    private static final String PREFS="masir_focus_guard";
    private static final String PREF_ACTIVE="active";
    private static final String PREF_ALLOWED="allowed_packages";
    private String lastRedirectedPackage="";
    private long lastRedirectAt=0;

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if(event==null) return;
        int type=event.getEventType();
        if(type!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && type!=AccessibilityEvent.TYPE_WINDOWS_CHANGED) return;
        SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
        if(!prefs.getBoolean(PREF_ACTIVE,false)) return;
        CharSequence packageSequence=event.getPackageName();
        if(packageSequence==null) return;
        String pkg=packageSequence.toString();
        if(pkg.isEmpty() || isAllowed(pkg,prefs.getStringSet(PREF_ALLOWED,java.util.Collections.emptySet()))) return;
        long now=SystemClock.elapsedRealtime();
        if(pkg.equals(lastRedirectedPackage) && now-lastRedirectAt<900) return;
        lastRedirectedPackage=pkg; lastRedirectAt=now;
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    private boolean isAllowed(String pkg,Set<String> selected) {
        if(pkg.equals(getPackageName()) || pkg.equals("android") || pkg.equals("com.android.systemui") || isDefaultInputMethod(pkg)) return true;
        Intent home=new Intent(Intent.ACTION_MAIN); home.addCategory(Intent.CATEGORY_HOME);
        Intent dial=new Intent(Intent.ACTION_DIAL);
        Intent sms=new Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:"));
        Intent camera=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        Intent alarms=new Intent("android.intent.action.SHOW_ALARMS");
        Intent settings=new Intent(Settings.ACTION_SETTINGS);
        if(isHandler(pkg,home)||isHandler(pkg,dial)||isHandler(pkg,sms)||isHandler(pkg,camera)||isHandler(pkg,alarms)||isHandler(pkg,settings)) return true;
        try { getPackageManager().getApplicationInfo(pkg,0); }
        catch(PackageManager.NameNotFoundException ignored) { return false; }
        return selected!=null && selected.contains(pkg);
    }

    private boolean isDefaultInputMethod(String pkg) {
        String current=Settings.Secure.getString(getContentResolver(),Settings.Secure.DEFAULT_INPUT_METHOD);
        ComponentName component=current==null?null:ComponentName.unflattenFromString(current);
        return component!=null && pkg.equals(component.getPackageName());
    }

    private boolean isHandler(String pkg,Intent intent) {
        ResolveInfo info=getPackageManager().resolveActivity(intent,PackageManager.MATCH_DEFAULT_ONLY);
        return info!=null && info.activityInfo!=null && pkg.equals(info.activityInfo.packageName);
    }

    @Override public void onInterrupt() { }
}