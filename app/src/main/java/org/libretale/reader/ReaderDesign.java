package org.libretale.reader;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.View;
import android.widget.TextView;

/** Shared surfaces. All dimensions passed in are scaled pixels. */
final class ReaderDesign {
    private ReaderDesign() {}

    static void enter(View view,ReaderTheme theme,int distance) {
        android.content.Context context=view.getContext();
        android.view.accessibility.AccessibilityManager manager=context.getSystemService(
                android.view.accessibility.AccessibilityManager.class);
        if(theme.contrast || (manager!=null && manager.isTouchExplorationEnabled())
                || !android.animation.ValueAnimator.areAnimatorsEnabled()
                || !context.getSharedPreferences("reader",0).getBoolean("soft_motion",true))return;
        view.setTranslationY(distance);
        view.animate().translationY(0).setDuration(155)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    // Inside the app use the current palette. Let Android deliver notices over dialogs
    // or while the activity is in the background, without opening a new window.
    static void notice(android.app.Activity host,ReaderTheme theme,CharSequence value) {
        android.view.accessibility.AccessibilityManager manager=host.getSystemService(
                android.view.accessibility.AccessibilityManager.class);
        View content=host.findViewById(android.R.id.content);
        if(!host.hasWindowFocus() || !(content instanceof android.widget.FrameLayout)
                || (manager!=null && manager.isTouchExplorationEnabled())) {
            android.widget.Toast.makeText(host.getApplicationContext(),value,android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        android.widget.FrameLayout frame=(android.widget.FrameLayout)content;
        String tag="LibreTale.notice";
        View previous=frame.findViewWithTag(tag);
        if(previous!=null)frame.removeView(previous);
        android.content.SharedPreferences prefs=host.getSharedPreferences("reader",0);
        float unit=host.getResources().getDisplayMetrics().density*prefs.getFloat("interface_scale",1f);
        int space=Math.round(14*unit);
        TextView label=new TextView(host);
        label.setTag(tag);
        label.setTextColor(theme.ink);
        label.setTextSize(15*prefs.getFloat("font_scale",1f));
        if(prefs.getBoolean("bold_text",false))label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setGravity(android.view.Gravity.CENTER_VERTICAL);
        label.setPadding(space,space,space,space);
        label.setBackground(panel(theme,Math.round(18*unit),Math.max(1,Math.round(unit)),true));
        Drawable icon=host.getDrawable(R.drawable.ic_info).mutate();
        icon.setTint(theme.accent);
        icon.setBounds(0,0,Math.round(21*unit),Math.round(21*unit));
        label.setCompoundDrawablesRelative(icon,null,null,null);
        label.setCompoundDrawablePadding(Math.round(10*unit));
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        lift(label,theme,Math.round(7*unit),true);
        android.widget.FrameLayout.LayoutParams lp=new android.widget.FrameLayout.LayoutParams(-2,-2,
                android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL);
        android.view.WindowInsets insets=frame.getRootWindowInsets();
        android.graphics.Insets bars=insets==null?android.graphics.Insets.NONE:
                insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
        lp.setMargins(space+bars.left,space+bars.top,space+bars.right,space);
        frame.addView(label,lp);
        label.setText(value);
        enter(label,theme,-space);
        label.setOnClickListener(v->frame.removeView(v));
        int timeout=manager==null?3500:manager.getRecommendedTimeoutMillis(3500,
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT);
        label.postDelayed(()->frame.removeView(label),timeout);
    }

    static android.app.Notification.Builder notification(android.content.Context context,String channel,int icon) {
        android.content.SharedPreferences prefs=context.getSharedPreferences("reader",0);
        ReaderTheme theme=new ReaderTheme(ReaderTheme.fromStoredSelection(prefs.getInt("theme",-1)),
                prefs.getBoolean("high_contrast",false));
        return new android.app.Notification.Builder(context,channel).setSmallIcon(icon)
                .setColor(theme.accent).setOnlyAlertOnce(true).setShowWhen(false).setOngoing(true);
    }

    static GradientDrawable panel(ReaderTheme t,int radius,int unit,boolean prominent) {
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{prominent?t.highlight():t.raised(),t.surface});
        d.setCornerRadius(radius);
        d.setStroke(Math.max(1,unit*(prominent||t.contrast?2:1)),prominent?t.accent:t.edge());
        return d;
    }

    static GradientDrawable primary(ReaderTheme t,int radius) {
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{t.shine(),t.accent});
        d.setCornerRadius(radius);
        return d;
    }

    static GradientDrawable field(ReaderTheme t,int radius,int unit) {
        GradientDrawable d=panel(t,radius,unit,false);
        d.setStroke(Math.max(2,unit*2),new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{}},new int[]{t.accent,t.muted}));
        return d;
    }

    static void lift(View v,ReaderTheme t,int height,boolean glow) {
        v.setElevation(t.contrast?0:height);
        int shadow=glow && !t.light?t.accent:Color.BLACK;
        v.setOutlineAmbientShadowColor(shadow);
        v.setOutlineSpotShadowColor(shadow);
    }

    static RippleDrawable interactive(ReaderTheme t,Drawable fill,int radius,int unit) {
        GradientDrawable focus=new GradientDrawable();
        focus.setColor(Color.TRANSPARENT);
        focus.setCornerRadius(radius);
        focus.setStroke(Math.max(2,unit*2),t.ink);
        StateListDrawable outline=new StateListDrawable();
        outline.addState(new int[]{android.R.attr.state_focused},focus);
        outline.addState(new int[0],new ColorDrawable(Color.TRANSPARENT));
        return new RippleDrawable(ColorStateList.valueOf(t.light?0x18000000:0x20ffffff),
                new LayerDrawable(new Drawable[]{fill,outline}),null);
    }

    static void heading(TextView text,ReaderTheme t,int unit) {
        text.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        text.setLetterSpacing(-0.012f);
        text.setTextColor(t.accent);
        text.setAccessibilityHeading(true);
        text.setIncludeFontPadding(false);
        text.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        if (!t.light && !t.contrast)
            text.setShadowLayer(7f*unit,0,unit,(t.accent&0xFFFFFF)|0x24000000);
    }

    static void progress(android.widget.ProgressBar bar,ReaderTheme t,int pixels) {
        GradientDrawable track=new GradientDrawable();
        track.setColor(t.contrast?t.paper:t.border);
        track.setCornerRadius(pixels);
        if (t.contrast)track.setStroke(Math.max(1,pixels/5),t.ink);
        GradientDrawable amount=primary(t,pixels);
        ClipDrawable clip=new ClipDrawable(amount,android.view.Gravity.START,ClipDrawable.HORIZONTAL);
        LayerDrawable layers=new LayerDrawable(new Drawable[]{track,clip});
        layers.setId(0,android.R.id.background);
        layers.setId(1,android.R.id.progress);
        for (int i=0;i<2;i++) {
            layers.setLayerHeight(i,pixels);
            layers.setLayerGravity(i,android.view.Gravity.CENTER_VERTICAL|android.view.Gravity.FILL_HORIZONTAL);
        }
        bar.setProgressTintList(null);
        bar.setProgressBackgroundTintList(null);
        bar.setProgressDrawable(layers);
    }

    static final class SkipGlyph extends Drawable {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String number;
        private final boolean forward;
        private final Path arrow=new Path();
        SkipGlyph(int seconds,boolean forward,int color,boolean bold) {
            this.forward=forward;
            number=Integer.toString(seconds);
            paint.setColor(color);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.create("sans-serif-medium",Typeface.NORMAL));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            arrow.moveTo(15,1); arrow.lineTo(20,5); arrow.lineTo(15,9);
        }
        @Override public void draw(Canvas c) {
            Rect b=getBounds();
            int save=c.save();
            c.translate(b.left,b.top);
            c.scale(b.width()/36f,b.height()/36f);
            int direction=c.save();
            if (!forward)c.scale(-1,1,18,18);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.3f);
            c.drawArc(4,5,32,33,-51,321,false,paint);
            c.drawPath(arrow,paint);
            c.restoreToCount(direction);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(number.length()>2?10:13);
            c.drawText(number,18,19-(paint.ascent()+paint.descent())/2,paint);
            c.restoreToCount(save);
        }
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        @Override public void setAlpha(int a){paint.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
    }

    // A stationary wash of accent light. Rebuild shaders only on window resize.
    static final class Backdrop extends Drawable {
        private final ReaderTheme theme;
        private final Paint paint=new Paint(Paint.DITHER_FLAG);
        private Shader wash;
        Backdrop(ReaderTheme theme){this.theme=theme;}
        @Override protected void onBoundsChange(Rect b) {
            if (theme.contrast || b.isEmpty())return;
            wash=new RadialGradient(b.right,b.top,Math.max(b.width(),b.height()),
                    new int[]{theme.glow(),theme.paperStart,theme.paper},new float[]{0,.33f,.78f},Shader.TileMode.CLAMP);
        }
        @Override public void draw(Canvas c) {
            paint.setShader(wash);
            paint.setColor(theme.paper);
            c.drawRect(getBounds(),paint);
        }
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
        @Override public void setAlpha(int a){paint.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
    }

    // A small non-interactive waveform in the unused upper corner of a home tile.
    static final class Wave extends Drawable {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float unit;
        private final int[] heights;
        Wave(ReaderTheme t,float unit,boolean radio) {
            this.unit=unit;
            heights=radio?new int[]{4,10,18,8,23,14,6,12,4}:new int[]{4,8,13,17,22,17,13,8,4};
            paint.setStrokeWidth(2.5f*unit);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(ReaderTheme.mix(t.raised(),t.accent,44));
        }
        @Override public void draw(Canvas c) {
            Rect b=getBounds();
            if (b.width()<unit*120)return;
            for(int i=0;i<heights.length;i++){
                float x=b.right-unit*(16+5*i),y=b.top+unit*24,h=heights[i]*unit*.5f;
                c.drawLine(x,y-h,x,y+h,paint);
            }
        }
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        @Override public void setAlpha(int a){paint.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
    }
}
