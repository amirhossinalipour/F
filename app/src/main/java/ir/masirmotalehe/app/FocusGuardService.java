package ir.masirmotalehe.app;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.Set;

public class FocusGuardService extends AccessibilityService {
    private static final String PREFS="masir_focus_guard";
    private static final String PREF_ACTIVE="active";
    private static final String PREF_ALLOWED="allowed_packages";
    private static final String PREF_REMAINING="session_remaining_ms";
    private static final String PREF_UPDATED="session_updated_at";
    private static final String PREF_PAUSED="session_paused";
    private static final String PREF_ATTEMPTS="app_attempts_json";
    private static final String PREF_TEMP_PACKAGE="temporary_package";
    private static final String PREF_TEMP_UNTIL="temporary_until";
    private static final String PREF_TEMP_ACCESS="temporary_access_json";
    private static final String PREF_SUBJECT="focus_subject";
    private static final int MAX_APP_VISITS=3;
    private static final long MIN_APP_USE_MS=5L*60L*1000L;
    private static final long MAX_APP_USE_MS=15L*60L*1000L;

    private final Handler handler=new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private View focusOverlay;
    private TextView remainingText;
    private String promptedPackage="";
    private String promptedLabel="";
    private int selectedUseMinutes=15;
    private boolean returningToStudy=false;
    private String currentForegroundPackage="";
    private Typeface appTypeface;
    private Typeface appBoldTypeface;

    private final Runnable ticker=new Runnable(){
        @Override public void run(){
            SharedPreferences p=prefs();
            if(!p.getBoolean(PREF_ACTIVE,false)) { handler.postDelayed(this,1000); return; }
            long remaining=getSessionRemainingMs(p);
            if(remaining<=0){endFocusSession();return;}
            if(remainingText!=null)remainingText.setText("زمان باقی‌ماندهٔ پارت: "+formatTime(remaining));
            if(pruneExpiredTemporaryAccess()){
                returnToStudy("زمان استفاده از برنامه تمام شد.");
                return;
            }
            handler.postDelayed(this,1000);
        }
    };

    @Override public void onServiceConnected(){
        super.onServiceConnected();
        loadAppTypeface();
        windowManager=(WindowManager)getSystemService(WINDOW_SERVICE);
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    private SharedPreferences prefs(){return getSharedPreferences(PREFS,MODE_PRIVATE);}

    private JSONObject readTemporaryAccessMap(){
        SharedPreferences p=prefs();
        JSONObject grants;
        try{grants=new JSONObject(p.getString(PREF_TEMP_ACCESS,"{}"));}
        catch(Exception ignored){grants=new JSONObject();}

        // Migrate the previous single-app grant without resetting its expiration.
        String legacyPackage=p.getString(PREF_TEMP_PACKAGE,"");
        long legacyUntil=p.getLong(PREF_TEMP_UNTIL,0L);
        if(!legacyPackage.isEmpty() && legacyUntil>0){
            try{
                if(!grants.has(legacyPackage))grants.put(legacyPackage,legacyUntil);
            }catch(Exception ignored){}
            p.edit().putString(PREF_TEMP_ACCESS,grants.toString())
                .remove(PREF_TEMP_PACKAGE).remove(PREF_TEMP_UNTIL).apply();
        }
        return grants;
    }

    private long getTemporaryAccessUntil(String pkg){
        return readTemporaryAccessMap().optLong(pkg,0L);
    }

    private void saveTemporaryAccess(String pkg,long until){
        if(pkg==null || pkg.isEmpty())return;
        JSONObject grants=readTemporaryAccessMap();
        try{
            grants.put(pkg,until);
            prefs().edit().putString(PREF_TEMP_ACCESS,grants.toString()).apply();
        }catch(Exception ignored){}
    }

    private void removeTemporaryAccess(String pkg){
        if(pkg==null || pkg.isEmpty())return;
        JSONObject grants=readTemporaryAccessMap();
        grants.remove(pkg);
        prefs().edit().putString(PREF_TEMP_ACCESS,grants.toString()).apply();
    }

    /**
     * Remove expired grants. Only redirect when the app whose grant expired
     * is still the foreground app; other expired grants are silently discarded
     * and will be checked again if the user opens those apps later.
     */
    private boolean pruneExpiredTemporaryAccess(){
        JSONObject grants=readTemporaryAccessMap();
        Iterator<String> keys=grants.keys();
        java.util.ArrayList<String> expiredPackages=new java.util.ArrayList<>();
        long now=System.currentTimeMillis();
        boolean foregroundExpired=false;

        // Never mutate JSONObject while iterating over its keys. On Android this
        // can invalidate the iterator and crash the service when several grants expire.
        while(keys.hasNext()){
            String pkg=keys.next();
            long until=grants.optLong(pkg,0L);
            if(until<=0 || now>=until){
                if(pkg.equals(currentForegroundPackage) && until>0)foregroundExpired=true;
                expiredPackages.add(pkg);
            }
        }

        for(String pkg:expiredPackages)grants.remove(pkg);
        if(!expiredPackages.isEmpty())
            prefs().edit().putString(PREF_TEMP_ACCESS,grants.toString()).apply();
        return foregroundExpired;
    }

    private boolean hasTemporaryAccess(String pkg){
        long until=getTemporaryAccessUntil(pkg);
        if(until>System.currentTimeMillis())return true;
        if(until>0)removeTemporaryAccess(pkg);
        return false;
    }

    private void loadAppTypeface(){
        if(appTypeface!=null)return;
        try{
            appTypeface=Typeface.createFromAsset(getAssets(),"fonts/Vazirmatn[wght].ttf");
            appBoldTypeface=Typeface.create(appTypeface,Typeface.BOLD);
        }catch(Exception ignored){
            appTypeface=Typeface.create("sans-serif",Typeface.NORMAL);
            appBoldTypeface=Typeface.create("sans-serif",Typeface.BOLD);
        }
    }

    private long getSessionRemainingMs(SharedPreferences p){
        long remaining=Math.max(0L,p.getLong(PREF_REMAINING,0L));
        if(!p.getBoolean(PREF_PAUSED,false)){
            long updated=p.getLong(PREF_UPDATED,System.currentTimeMillis());
            remaining-=Math.max(0L,System.currentTimeMillis()-updated);
        }
        return Math.max(0L,remaining);
    }

    private String formatTime(long ms){
        long seconds=Math.max(0,ms/1000);
        long hours=seconds/3600,minutes=(seconds%3600)/60,secs=seconds%60;
        return String.format(java.util.Locale.US,"%02d:%02d:%02d",hours,minutes,secs);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        if(event==null)return;

        // Window-state changes identify the newly foregrounded app. Windows-changed
        // events are noisy (dialogs/overlays/system windows) and can make the guard
        // mistake an overlay for an app switch.
        if(event.getEventType()!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return;

        CharSequence seq=event.getPackageName();
        if(seq==null)return;
        String pkg=seq.toString();
        if(pkg.isEmpty())return;

        // The accessibility overlay is hosted by this app. Android may emit a
        // window-state event for the overlay itself as soon as it is attached.
        // Do not treat that event as a real app switch and, most importantly,
        // do not close the prompt that generated it.
        if(pkg.equals(getPackageName())){
            if(focusOverlay==null)currentForegroundPackage=pkg;
            return;
        }

        // Track actual external foreground windows. System UI and biometric UI
        // are exempt from the guard prompt, but must never dismiss an existing
        // app-specific warning merely because their own window changed.
        currentForegroundPackage=pkg;
        if(pkg.equals("android") || pkg.equals("com.android.systemui") ||
                isBiometricSystemComponent(pkg))return;
        SharedPreferences p=prefs();
        if(!p.getBoolean(PREF_ACTIVE,false))return;
        if(getSessionRemainingMs(p)<=0){endFocusSession();return;}

        Set<String> selected=p.getStringSet(PREF_ALLOWED,java.util.Collections.emptySet());
        if(isAllowed(pkg,selected)){
            // If the user switched away from the blocked app while its prompt was
            // open, dismiss the stale prompt so the allowed app can be used.
            if(focusOverlay!=null && !pkg.equals(promptedPackage))removeOverlay();
            return;
        }

        // Each app owns its own absolute expiration timestamp. Switching away and
        // back leaves the original deadline untouched.
        if(hasTemporaryAccess(pkg)){
            if(focusOverlay!=null && !pkg.equals(promptedPackage))removeOverlay();
            return;
        }

        if(focusOverlay!=null && pkg.equals(promptedPackage))return;

        int used=getAttemptCount(pkg);
        if(used>=MAX_APP_VISITS){
            returnToStudy("سه فرصت استفاده از این برنامه تمام شده است.");
            return;
        }

        // If another app's prompt is already visible, replace it with the app
        // that is now actually in the foreground instead of ignoring this event.
        showWarning(pkg);
    }

    private boolean isAllowed(String pkg,Set<String> selected){
        if(pkg==null || pkg.isEmpty())return true;
        if(pkg.equals(getPackageName()) || pkg.equals("android") || pkg.equals("com.android.systemui") ||
                isDefaultInputMethod(pkg) || isBiometricSystemComponent(pkg))return true;

        // Only essential system handlers and the operating system's biometric
        // authentication components bypass the user's allowlist.
        // Preinstalled/system apps such as Chrome, Google and YouTube must remain
        // controllable when the user has not selected them.
        Intent home=new Intent(Intent.ACTION_MAIN);home.addCategory(Intent.CATEGORY_HOME);
        Intent dial=new Intent(Intent.ACTION_DIAL);
        Intent sms=new Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:"));
        Intent camera=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        Intent alarms=new Intent("android.intent.action.SHOW_ALARMS");
        Intent settings=new Intent(Settings.ACTION_SETTINGS);
        if(isHandler(pkg,home)||isHandler(pkg,dial)||isHandler(pkg,sms)||isHandler(pkg,camera)||isHandler(pkg,alarms)||isHandler(pkg,settings))return true;
        return selected!=null && selected.contains(pkg);
    }

    private boolean isBiometricSystemComponent(String pkg){
        // Samsung One UI biometric UI and authentication services.
        // Keep this list narrow so ordinary preinstalled apps remain restrictable.
        return "com.samsung.android.biometrics.app.setting".equals(pkg) ||
                "com.samsung.android.biometrics".equals(pkg) ||
                "com.samsung.android.authfw".equals(pkg) ||
                "com.samsung.android.bio.face.service".equals(pkg);
    }

    private boolean isDefaultInputMethod(String pkg){
        String current=Settings.Secure.getString(getContentResolver(),Settings.Secure.DEFAULT_INPUT_METHOD);
        ComponentName component=current==null?null:ComponentName.unflattenFromString(current);
        return component!=null && pkg.equals(component.getPackageName());
    }

    private boolean isHandler(String pkg,Intent intent){
        ResolveInfo info=getPackageManager().resolveActivity(intent,PackageManager.MATCH_DEFAULT_ONLY);
        return info!=null && info.activityInfo!=null && pkg.equals(info.activityInfo.packageName);
    }

    private int getAttemptCount(String pkg){
        try{return new JSONObject(prefs().getString(PREF_ATTEMPTS,"{}")).optInt(pkg,0);}
        catch(Exception ignored){return 0;}
    }

    private void saveAttemptCount(String pkg,int count){
        try{
            JSONObject values=new JSONObject(prefs().getString(PREF_ATTEMPTS,"{}"));
            values.put(pkg,count);
            prefs().edit().putString(PREF_ATTEMPTS,values.toString()).apply();
        }catch(Exception ignored){}
    }

    private String getAppLabel(String pkg){
        try{return String.valueOf(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)));}
        catch(Exception ignored){return pkg;}
    }

    private int dp(float value){return (int)TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,value,getResources().getDisplayMetrics());}

    private GradientDrawable rounded(int fill,int stroke){
        GradientDrawable d=new GradientDrawable();
        d.setColor(fill);d.setCornerRadius(dp(20));d.setStroke(dp(1),stroke);return d;
    }

    private TextView text(String value,float size,int color,boolean bold){
        if(appTypeface==null)loadAppTypeface();
        TextView t=new TextView(this);t.setText(value);t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP,size);t.setGravity(Gravity.CENTER);
        t.setTextDirection(View.TEXT_DIRECTION_RTL);t.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        t.setTypeface(bold?appBoldTypeface:appTypeface);
        t.setPadding(dp(6),dp(5),dp(6),dp(5));return t;
    }

    private Button button(String label,int fill,int foreground){
        if(appTypeface==null)loadAppTypeface();
        Button b=new Button(this);b.setText(label);b.setTextColor(foreground);b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP,14);b.setTypeface(appBoldTypeface);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                rounded(fill,foreground==Color.WHITE?0x66515E82:0x88E59A55),null));
        b.setMinHeight(dp(52));b.setPadding(dp(16),dp(10),dp(16),dp(10));
        b.setElevation(dp(2));return b;
    }

    private LinearLayout createCard(){
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);card.setPadding(dp(22),dp(23),dp(22),dp(22));
        GradientDrawable background=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF222D50,0xFF151D3A,0xFF11182F});
        background.setCornerRadius(dp(25));
        background.setStroke(dp(1),0x88E59A55);
        card.setBackground(background);
        card.setElevation(dp(18));
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return card;
    }

    private void addGap(LinearLayout parent,int height){View gap=new View(this);parent.addView(gap,new LinearLayout.LayoutParams(1,dp(height)));}

    private LinearLayout brandHeader(){
        LinearLayout header=new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView mark=text("◉",19,0xFFFFC477,true);
        mark.setBackground(rounded(0x33E59A55,0x88E59A55));
        LinearLayout.LayoutParams markLp=new LinearLayout.LayoutParams(dp(43),dp(43));
        markLp.setMargins(0,0,0,0);
        header.addView(mark,markLp);

        LinearLayout copy=new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(Gravity.CENTER_VERTICAL);
        copy.setPadding(dp(10),0,0,0);
        TextView brand=text("مسیر مطالعه",15,Color.WHITE,true);
        brand.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        TextView subtitle=text("نگهبان تمرکز",11,0xFFFFBD73,true);
        subtitle.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        copy.addView(brand,new LinearLayout.LayoutParams(-1,-2));
        copy.addView(subtitle,new LinearLayout.LayoutParams(-1,-2));
        header.addView(copy,new LinearLayout.LayoutParams(0,-2,1f));
        return header;
    }

    private TextView infoPill(String label,int foreground,int background,int stroke){
        TextView pill=text(label,11,foreground,true);
        pill.setBackground(rounded(background,stroke));
        pill.setPadding(dp(12),dp(7),dp(12),dp(7));
        return pill;
    }

    private View accentDivider(){
        View line=new View(this);
        GradientDrawable shade=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x00E59A55,0xAAE59A55,0x00E59A55});
        shade.setCornerRadius(dp(2));
        line.setBackground(shade);
        return line;
    }

    private void showWarning(String pkg){
        promptedPackage=pkg;promptedLabel=getAppLabel(pkg);
        selectedUseMinutes=15;

        LinearLayout card=createCard();
        card.addView(brandHeader(),new LinearLayout.LayoutParams(-1,-2));
        addGap(card,16);
        card.addView(accentDivider(),new LinearLayout.LayoutParams(-1,dp(1)));
        addGap(card,15);
        card.addView(infoPill("●  پارت مطالعه فعال است",0xFFFFC477,0x333E3451,0x668A633F),
                new LinearLayout.LayoutParams(-2,-2));
        addGap(card,10);
        card.addView(text("مطالعه‌ات هنوز ادامه دارد",22,Color.WHITE,true),
                new LinearLayout.LayoutParams(-1,-2));

        String subject=prefs().getString(PREF_SUBJECT,"مطالعه");
        addGap(card,4);
        card.addView(text("پارت «"+subject+"» هنوز در جریانه.",14,0xFFD1D9EF,false),
                new LinearLayout.LayoutParams(-1,-2));
        addGap(card,13);

        TextView appPrompt=text("برای استفاده از «"+promptedLabel+"» به زمان موقت نیاز داری؟",15,0xFFF4F1EA,true);
        card.addView(appPrompt,new LinearLayout.LayoutParams(-1,-2));
        addGap(card,13);

        remainingText=text("زمان باقی‌ماندهٔ پارت  "+formatTime(getSessionRemainingMs(prefs())),14,0xFFFFC477,true);
        remainingText.setBackground(rounded(0x33404D74,0x665B6990));
        remainingText.setPadding(dp(13),dp(12),dp(13),dp(12));
        card.addView(remainingText,new LinearLayout.LayoutParams(-1,-2));

        addGap(card,10);
        int used=getAttemptCount(pkg);
        LinearLayout chanceRow=new LinearLayout(this);
        chanceRow.setOrientation(LinearLayout.HORIZONTAL);
        chanceRow.setGravity(Gravity.CENTER_VERTICAL);
        chanceRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView chanceLabel=text("فرصت‌های باقی‌مانده",12,0xFFB9C4DE,false);
        chanceLabel.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        TextView chanceValue=text((MAX_APP_VISITS-used)+" از ۳",12,0xFFFFC477,true);
        chanceValue.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);
        chanceRow.addView(chanceLabel,new LinearLayout.LayoutParams(0,-2,1f));
        chanceRow.addView(chanceValue,new LinearLayout.LayoutParams(-2,-2));
        card.addView(chanceRow,new LinearLayout.LayoutParams(-1,-2));

        addGap(card,17);
        LinearLayout actions=new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        Button no=button("نه، بازگشت به مطالعه",0xFFE59A55,0xFF17203C);
        Button yes=button("بله، به این برنامه نیاز دارم",0xFF2A3658,Color.WHITE);
        actions.addView(no,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams yesLp=new LinearLayout.LayoutParams(-1,-2);
        yesLp.topMargin=dp(8);
        actions.addView(yes,yesLp);
        card.addView(actions,new LinearLayout.LayoutParams(-1,-2));

        yes.setOnClickListener(v->showDurationPicker());
        no.setOnClickListener(v->returnToStudy("به مسیر مطالعه برگشتی."));
        if(focusOverlay==null)showOverlay(card);
        else replaceOverlayContent(card);
    }

    private void showDurationPicker(){
        if(focusOverlay==null)return;
        LinearLayout card=createCard();
        card.addView(brandHeader(),new LinearLayout.LayoutParams(-1,-2));
        addGap(card,16);
        card.addView(accentDivider(),new LinearLayout.LayoutParams(-1,dp(1)));
        addGap(card,15);
        card.addView(infoPill("اجازهٔ موقت",0xFFFFC477,0x333E3451,0x668A633F),
                new LinearLayout.LayoutParams(-2,-2));
        addGap(card,10);
        card.addView(text("چقدر زمان نیاز داری؟",21,Color.WHITE,true),
                new LinearLayout.LayoutParams(-1,-2));
        addGap(card,4);
        card.addView(text("برای استفاده از «"+promptedLabel+"» یک بازهٔ محدود انتخاب کن.",13,0xFFD1D9EF,false),
                new LinearLayout.LayoutParams(-1,-2));
        addGap(card,15);

        TextView value=text(selectedUseMinutes+" دقیقه",29,0xFFFFC477,true);
        value.setBackground(rounded(0x33404D74,0x665B6990));
        value.setPadding(dp(14),dp(10),dp(14),dp(10));
        card.addView(value,new LinearLayout.LayoutParams(-1,-2));

        SeekBar seek=new SeekBar(this);
        seek.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        final int minUseMinutes=(int)(MIN_APP_USE_MS/60000L);
        final int maxUseMinutes=(int)(MAX_APP_USE_MS/60000L);
        seek.setMax(maxUseMinutes-minUseMinutes);
        seek.setProgress(Math.max(0,Math.min(seek.getMax(),selectedUseMinutes-minUseMinutes)));
        seek.setPadding(dp(3),dp(10),dp(3),dp(10));
        if(android.os.Build.VERSION.SDK_INT>=21){
            seek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFE59A55));
            seek.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFFC477));
            seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x66515E82));
        }
        card.addView(seek,new LinearLayout.LayoutParams(-1,dp(54)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
                selectedUseMinutes=progress+minUseMinutes;
                value.setText(selectedUseMinutes+" دقیقه");
            }
            @Override public void onStartTrackingTouch(SeekBar bar){}
            @Override public void onStopTrackingTouch(SeekBar bar){}
        });

        LinearLayout range=new LinearLayout(this);
        range.setGravity(Gravity.CENTER_VERTICAL);
        range.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        TextView min=text("۵ دقیقه",10,0xFF9EABC9,false);
        TextView max=text("۳۰ دقیقه",10,0xFF9EABC9,false);
        range.addView(min,new LinearLayout.LayoutParams(0,-2,1f));
        range.addView(max,new LinearLayout.LayoutParams(0,-2,1f));
        card.addView(range,new LinearLayout.LayoutParams(-1,-2));

        addGap(card,16);
        Button confirm=button("تأیید و شروع زمان",0xFFE59A55,0xFF17203C);
        Button back=button("بازگشت",0xFF2A3658,Color.WHITE);
        card.addView(confirm,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams backLp=new LinearLayout.LayoutParams(-1,-2);
        backLp.topMargin=dp(8);
        card.addView(back,backLp);
        confirm.setOnClickListener(v->grantTemporaryAccess());
        back.setOnClickListener(v->showWarning(promptedPackage));
        replaceOverlayContent(card);
    }

    private void showOverlay(View content){
        if(windowManager==null)windowManager=(WindowManager)getSystemService(WINDOW_SERVICE);
        FrameLayout root=new FrameLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xF5081028,0xF2101633,0xF5081028}));
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);scroll.setClipToPadding(false);
        FrameLayout.LayoutParams scrollLp=new FrameLayout.LayoutParams(-1,-1);
        root.addView(scroll,scrollLp);
        FrameLayout center=new FrameLayout(this);
        scroll.addView(center,new ScrollView.LayoutParams(-1,-1));
        FrameLayout.LayoutParams cardLp=new FrameLayout.LayoutParams(Math.min(getResources().getDisplayMetrics().widthPixels-dp(34),dp(480)),-2,Gravity.CENTER);
        cardLp.setMargins(dp(17),dp(24),dp(17),dp(24));
        center.addView(content,cardLp);
        root.setFocusableInTouchMode(true);
        root.setOnKeyListener((v,keyCode,event)->{
            if(keyCode==android.view.KeyEvent.KEYCODE_BACK && event.getAction()==android.view.KeyEvent.ACTION_UP){returnToStudy("به مسیر مطالعه برگشتی.");return true;}
            return false;
        });
        WindowManager.LayoutParams params=new WindowManager.LayoutParams(-1,-1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        params.gravity=Gravity.CENTER;
        try{windowManager.addView(root,params);focusOverlay=root;}
        catch(Exception e){focusOverlay=null;returnToStudy("نمایش صفحهٔ هشدار ممکن نشد.");}
    }

    private void replaceOverlayContent(View content){
        if(focusOverlay==null)return;
        try{
            FrameLayout root=(FrameLayout)focusOverlay;
            ScrollView scroll=(ScrollView)root.getChildAt(0);
            FrameLayout center=(FrameLayout)scroll.getChildAt(0);
            center.removeAllViews();
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(Math.min(getResources().getDisplayMetrics().widthPixels-dp(34),dp(480)),-2,Gravity.CENTER);
            lp.setMargins(dp(17),dp(24),dp(17),dp(24));
            center.addView(content,lp);
        }catch(Exception e){returnToStudy("نمایش زمان استفاده ممکن نشد.");}
    }

    private void removeOverlay(){
        if(focusOverlay!=null && windowManager!=null){
            try{windowManager.removeView(focusOverlay);}catch(Exception ignored){}
        }
        focusOverlay=null;
        remainingText=null;
        promptedPackage="";
        promptedLabel="";
    }

    private void grantTemporaryAccess(){
        SharedPreferences p=prefs();
        int used=getAttemptCount(promptedPackage);
        if(used>=MAX_APP_VISITS){returnToStudy("سه فرصت استفاده از این برنامه تمام شده است.");return;}
        selectedUseMinutes=Math.max((int)(MIN_APP_USE_MS/60000L),
                Math.min((int)(MAX_APP_USE_MS/60000L),selectedUseMinutes));
        long until=System.currentTimeMillis()+selectedUseMinutes*60L*1000L;
        saveAttemptCount(promptedPackage,used+1);
        saveTemporaryAccess(promptedPackage,until);
        removeOverlay();
        Toast.makeText(this,"زمان استفاده: "+selectedUseMinutes+" دقیقه",Toast.LENGTH_SHORT).show();
    }

    private void returnToStudy(String message){
        if(returningToStudy)return;
        returningToStudy=true;
        // Keep all still-valid per-app grants when returning to the study app.
        // A different blocked app or a manual app switch must not revoke them.
        removeOverlay();
        try{
            Intent intent=new Intent(this,MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            intent.putExtra("focus_returned",true);
            startActivity(intent);
        }catch(Exception ignored){performGlobalAction(GLOBAL_ACTION_HOME);}
        if(message!=null&&!message.isEmpty())Toast.makeText(this,message,Toast.LENGTH_SHORT).show();
        handler.postDelayed(()->returningToStudy=false,1200);
    }

    private void endFocusSession(){
        removeOverlay();
        prefs().edit().putBoolean(PREF_ACTIVE,false)
            .remove(PREF_TEMP_ACCESS).remove(PREF_TEMP_PACKAGE).remove(PREF_TEMP_UNTIL).apply();
        returnToStudy("زمان پارت تمرکز به پایان رسید.");
    }

    @Override public void onInterrupt(){removeOverlay();}

    @Override public void onDestroy(){
        handler.removeCallbacks(ticker);
        removeOverlay();
        super.onDestroy();
    }
}