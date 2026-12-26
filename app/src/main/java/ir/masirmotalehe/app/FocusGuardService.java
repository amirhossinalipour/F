package ir.masirmotalehe.app;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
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
    private static final String PREF_SUBJECT="focus_subject";
    private static final int MAX_APP_VISITS=3;
    private static final long MIN_APP_USE_MS=5L*60L*1000L;
    private static final long MAX_APP_USE_MS=60L*60L*1000L;

    private final Handler handler=new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private View focusOverlay;
    private TextView remainingText;
    private String promptedPackage="";
    private String promptedLabel="";
    private int selectedUseMinutes=15;
    private boolean returningToStudy=false;

    private final Runnable ticker=new Runnable(){
        @Override public void run(){
            SharedPreferences p=prefs();
            if(!p.getBoolean(PREF_ACTIVE,false)) { handler.postDelayed(this,1000); return; }
            long remaining=getSessionRemainingMs(p);
            if(remaining<=0){endFocusSession();return;}
            if(remainingText!=null)remainingText.setText("زمان باقی‌ماندهٔ پارت: "+formatTime(remaining));
            String temp=p.getString(PREF_TEMP_PACKAGE,"");
            long tempUntil=p.getLong(PREF_TEMP_UNTIL,0L);
            if(!temp.isEmpty() && tempUntil>0 && System.currentTimeMillis()>=tempUntil){
                prefs().edit().remove(PREF_TEMP_PACKAGE).remove(PREF_TEMP_UNTIL).apply();
                returnToStudy("زمان استفاده از برنامه تمام شد.");
                return;
            }
            handler.postDelayed(this,1000);
        }
    };

    @Override public void onServiceConnected(){
        super.onServiceConnected();
        windowManager=(WindowManager)getSystemService(WINDOW_SERVICE);
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    private SharedPreferences prefs(){return getSharedPreferences(PREFS,MODE_PRIVATE);}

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
        int type=event.getEventType();
        if(type!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && type!=AccessibilityEvent.TYPE_WINDOWS_CHANGED)return;
        SharedPreferences p=prefs();
        if(!p.getBoolean(PREF_ACTIVE,false))return;
        if(getSessionRemainingMs(p)<=0){endFocusSession();return;}
        CharSequence seq=event.getPackageName();
        if(seq==null)return;
        String pkg=seq.toString();
        if(pkg.isEmpty() || isAllowed(pkg,p.getStringSet(PREF_ALLOWED,java.util.Collections.emptySet())))return;

        String temporary=p.getString(PREF_TEMP_PACKAGE,"");
        long temporaryUntil=p.getLong(PREF_TEMP_UNTIL,0L);
        if(pkg.equals(temporary) && temporaryUntil>System.currentTimeMillis())return;
        if(pkg.equals(temporary) && temporaryUntil>0){
            p.edit().remove(PREF_TEMP_PACKAGE).remove(PREF_TEMP_UNTIL).apply();
            returnToStudy("زمان استفاده از برنامه تمام شد.");
            return;
        }

        if(focusOverlay!=null)return;
        int used=getAttemptCount(pkg);
        if(used>=MAX_APP_VISITS){
            returnToStudy("سه فرصت استفاده از این برنامه تمام شده است.");
            return;
        }
        showWarning(pkg);
    }

    private boolean isAllowed(String pkg,Set<String> selected){
        if(pkg.equals(getPackageName()) || pkg.equals("android") || pkg.equals("com.android.systemui") || isDefaultInputMethod(pkg))return true;
        try{
            ApplicationInfo info=getPackageManager().getApplicationInfo(pkg,0);
            if((info.flags & ApplicationInfo.FLAG_SYSTEM)!=0)return true;
        }catch(PackageManager.NameNotFoundException ignored){return false;}
        Intent home=new Intent(Intent.ACTION_MAIN);home.addCategory(Intent.CATEGORY_HOME);
        Intent dial=new Intent(Intent.ACTION_DIAL);
        Intent sms=new Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:"));
        Intent camera=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        Intent alarms=new Intent("android.intent.action.SHOW_ALARMS");
        Intent settings=new Intent(Settings.ACTION_SETTINGS);
        if(isHandler(pkg,home)||isHandler(pkg,dial)||isHandler(pkg,sms)||isHandler(pkg,camera)||isHandler(pkg,alarms)||isHandler(pkg,settings))return true;
        return selected!=null && selected.contains(pkg);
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
        TextView t=new TextView(this);t.setText(value);t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP,size);t.setGravity(Gravity.CENTER);
        t.setTextDirection(View.TEXT_DIRECTION_RTL);t.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setPadding(dp(6),dp(5),dp(6),dp(5));return t;
    }

    private Button button(String label,int fill,int foreground){
        Button b=new Button(this);b.setText(label);b.setTextColor(foreground);b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP,14);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        b.setBackground(rounded(fill,0x334E5A80));b.setMinHeight(dp(48));b.setPadding(dp(12),dp(8),dp(12),dp(8));
        return b;
    }

    private LinearLayout createCard(){
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);card.setPadding(dp(22),dp(22),dp(22),dp(22));
        card.setBackground(rounded(0xFF1B2446,0xFF46547D));
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return card;
    }

    private void addGap(LinearLayout parent,int height){View gap=new View(this);parent.addView(gap,new LinearLayout.LayoutParams(1,dp(height)));}

    private void showWarning(String pkg){
        if(focusOverlay!=null)return;
        promptedPackage=pkg;promptedLabel=getAppLabel(pkg);
        selectedUseMinutes=15;
        LinearLayout card=createCard();
        card.addView(text("مسیر مطالعه",13,0xFFE7AE74,true),new LinearLayout.LayoutParams(-1,-2));
        addGap(card,8);
        card.addView(text("مطالعه‌ات هنوز ادامه دارد",23,Color.WHITE,true),new LinearLayout.LayoutParams(-1,-2));
        String subject=prefs().getString(PREF_SUBJECT,"مطالعه");
        addGap(card,8);
        card.addView(text("پارت «"+subject+"» هنوز در جریانه.",15,0xFFD8DEEF,false),new LinearLayout.LayoutParams(-1,-2));
        TextView remaining=text("زمان باقی‌ماندهٔ پارت: "+formatTime(getSessionRemainingMs(prefs())),14,0xFFE7AE74,true);
        remainingText=remaining;
        addGap(card,6);
        card.addView(remaining,new LinearLayout.LayoutParams(-1,-2));
        addGap(card,14);
        card.addView(text("می‌خواهی از «"+promptedLabel+"» استفاده کنی؟",17,Color.WHITE,true),new LinearLayout.LayoutParams(-1,-2));
        addGap(card,4);
        int used=getAttemptCount(pkg);
        card.addView(text("فرصت‌های باقی‌مانده: "+(MAX_APP_VISITS-used)+" از ۳",13,0xFFB8C2DC,false),new LinearLayout.LayoutParams(-1,-2));
        addGap(card,18);
        LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);actions.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        Button yes=button("بله، لازمه",0xFFE7AE74,0xFF17203C);
        Button no=button("خیر، برگشت به مطالعه",0xFF293557,Color.WHITE);
        LinearLayout.LayoutParams actionLp=new LinearLayout.LayoutParams(0,-2,1f);actionLp.setMargins(dp(4),0,dp(4),0);
        actions.addView(yes,actionLp);actions.addView(no,new LinearLayout.LayoutParams(0,-2,1f));
        card.addView(actions,new LinearLayout.LayoutParams(-1,-2));
        yes.setOnClickListener(v->showDurationPicker());
        no.setOnClickListener(v->returnToStudy("به مسیر مطالعه برگشتی."));
        showOverlay(card);
    }

    private void showDurationPicker(){
        if(focusOverlay==null)return;
        LinearLayout card=createCard();
        card.addView(text("مدت استفاده از برنامه",21,Color.WHITE,true),new LinearLayout.LayoutParams(-1,-2));
        addGap(card,8);
        card.addView(text("برای «"+promptedLabel+"» چند دقیقه زمان لازم داری؟",14,0xFFD8DEEF,false),new LinearLayout.LayoutParams(-1,-2));
        addGap(card,8);
        TextView value=text("۱۵ دقیقه",24,0xFFE7AE74,true);
        card.addView(value,new LinearLayout.LayoutParams(-1,-2));
        SeekBar seek=new SeekBar(this);
        seek.setMax(55);seek.setProgress(10);
        if(android.os.Build.VERSION.SDK_INT>=21){
            seek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFE7AE74));
            seek.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFE7AE74));
        }
        card.addView(seek,new LinearLayout.LayoutParams(-1,dp(48)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
                selectedUseMinutes=progress+5;value.setText(selectedUseMinutes+" دقیقه");
            }
            @Override public void onStartTrackingTouch(SeekBar bar){}
            @Override public void onStopTrackingTouch(SeekBar bar){}
        });
        addGap(card,14);
        Button confirm=button("شروع زمان استفاده",0xFFE7AE74,0xFF17203C);
        Button back=button("بازگشت",0xFF293557,Color.WHITE);
        card.addView(confirm,new LinearLayout.LayoutParams(-1,-2));
        addGap(card,7);
        card.addView(back,new LinearLayout.LayoutParams(-1,-2));
        confirm.setOnClickListener(v->grantTemporaryAccess());
        back.setOnClickListener(v->showWarning(promptedPackage));
        replaceOverlayContent(card);
    }

    private void showOverlay(View content){
        if(windowManager==null)windowManager=(WindowManager)getSystemService(WINDOW_SERVICE);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(0xE8101633);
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
        focusOverlay=null;remainingText=null;
    }

    private void grantTemporaryAccess(){
        SharedPreferences p=prefs();
        int used=getAttemptCount(promptedPackage);
        if(used>=MAX_APP_VISITS){returnToStudy("سه فرصت استفاده از این برنامه تمام شده است.");return;}
        long until=System.currentTimeMillis()+selectedUseMinutes*60L*1000L;
        saveAttemptCount(promptedPackage,used+1);
        p.edit().putString(PREF_TEMP_PACKAGE,promptedPackage).putLong(PREF_TEMP_UNTIL,until).apply();
        removeOverlay();
        Toast.makeText(this,"زمان استفاده: "+selectedUseMinutes+" دقیقه",Toast.LENGTH_SHORT).show();
    }

    private void returnToStudy(String message){
        if(returningToStudy)return;
        returningToStudy=true;
        removeOverlay();
        prefs().edit().remove(PREF_TEMP_PACKAGE).remove(PREF_TEMP_UNTIL).apply();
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
        prefs().edit().putBoolean(PREF_ACTIVE,false).remove(PREF_TEMP_PACKAGE).remove(PREF_TEMP_UNTIL).apply();
        returnToStudy("زمان پارت تمرکز به پایان رسید.");
    }

    @Override public void onInterrupt(){removeOverlay();}

    @Override public void onDestroy(){
        handler.removeCallbacks(ticker);
        removeOverlay();
        super.onDestroy();
    }
}