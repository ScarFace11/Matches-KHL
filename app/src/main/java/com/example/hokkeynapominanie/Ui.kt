package com.example.hokkeynapominanie

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView

/** Yandex / Kinopoisk style palette: light gray background, white cards, dark text, yellow accents. */
object Palette {
    var BACKGROUND = Color.parseColor("#F2F3F5")
        private set
    var SURFACE = Color.parseColor("#FFFFFF")
        private set
    var TEXT = Color.parseColor("#111111")
        private set
    var TEXT_SECONDARY = Color.parseColor("#5F6672")
        private set
    val YELLOW = Color.parseColor("#FFDB4D")
    val ON_YELLOW = Color.parseColor("#1A1A1A")
    val ON_BLACK = Color.parseColor("#FFFFFF")
    var YELLOW_SOFT = Color.parseColor("#FFF4C2")
        private set
    var CHIP = Color.parseColor("#EEF0F4")
        private set
    var LIVE_BG = Color.parseColor("#FDE8E8")
        private set
    var LIVE_TEXT = Color.parseColor("#C5221F")
        private set
    var LIVE_CARD = Color.parseColor("#FFFAFA")
        private set
    var LIVE_BORDER = Color.parseColor("#F2CCCC")
        private set
    var BORDER = Color.parseColor("#E6E8EC")
        private set
    var DIVIDER = Color.parseColor("#EFF1F4")
        private set
    var HOME_BG = Color.parseColor("#E8F6EE")
        private set
    var HOME_TEXT = Color.parseColor("#18753C")
        private set
    var AWAY_BG = Color.parseColor("#EAF2FF")
        private set
    var AWAY_TEXT = Color.parseColor("#2454C6")
        private set
    var isDark = false
        private set

    fun applyTheme(context: Context) {
        val mode = MatchStore.themeMode(context)
        val dark = when (mode) {
            MatchStore.THEME_DARK -> true
            MatchStore.THEME_SYSTEM ->
                context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
        isDark = dark
        if (dark) {
            BACKGROUND = Color.parseColor("#121316")
            SURFACE = Color.parseColor("#1E2025")
            TEXT = Color.parseColor("#F2F3F5")
            TEXT_SECONDARY = Color.parseColor("#A2A9B5")
            YELLOW_SOFT = Color.parseColor("#3B3318")
            CHIP = Color.parseColor("#2A2D34")
            LIVE_BG = Color.parseColor("#4A2526")
            LIVE_TEXT = Color.parseColor("#FF9B95")
            LIVE_CARD = Color.parseColor("#241C1E")
            LIVE_BORDER = Color.parseColor("#5C3335")
            BORDER = Color.parseColor("#2E323A")
            DIVIDER = Color.parseColor("#2A2E35")
            HOME_BG = Color.parseColor("#1C3A2B")
            HOME_TEXT = Color.parseColor("#6DD58C")
            AWAY_BG = Color.parseColor("#1D2E4D")
            AWAY_TEXT = Color.parseColor("#8AB4FF")
        } else {
            BACKGROUND = Color.parseColor("#F2F3F5")
            SURFACE = Color.parseColor("#FFFFFF")
            TEXT = Color.parseColor("#111111")
            TEXT_SECONDARY = Color.parseColor("#5F6672")
            YELLOW_SOFT = Color.parseColor("#FFF4C2")
            CHIP = Color.parseColor("#EEF0F4")
            LIVE_BG = Color.parseColor("#FDE8E8")
            LIVE_TEXT = Color.parseColor("#C5221F")
            LIVE_CARD = Color.parseColor("#FFFAFA")
            LIVE_BORDER = Color.parseColor("#F2CCCC")
            BORDER = Color.parseColor("#E6E8EC")
            DIVIDER = Color.parseColor("#EFF1F4")
            HOME_BG = Color.parseColor("#E8F6EE")
            HOME_TEXT = Color.parseColor("#18753C")
            AWAY_BG = Color.parseColor("#EAF2FF")
            AWAY_TEXT = Color.parseColor("#2454C6")
        }
    }
}

object Ui {
    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun rounded(
        context: Context,
        fillColor: Int,
        radiusDp: Int = 20,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(context, radiusDp).toFloat()
        setColor(fillColor)
        if (strokeColor != null) {
            setStroke(dp(context, strokeWidthDp), strokeColor)
        }
    }

    fun circle(fillColor: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
    }

    fun cardBackground(
        context: Context,
        fillColor: Int = Palette.SURFACE,
        radius: Int = 20,
        strokeColor: Int? = Palette.BORDER
    ): GradientDrawable = rounded(context, fillColor, radius, strokeColor)

    fun label(
        context: Context,
        text: String,
        size: Int = 14,
        bold: Boolean = false,
        color: Int = Palette.TEXT
    ): TextView = TextView(context).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    fun roundedLabel(
        context: Context,
        text: String,
        bg: Int,
        fg: Int = Palette.TEXT,
        size: Int = 12,
        hPad: Int = 10,
        vPad: Int = 5,
        radius: Int = 10
    ): TextView = label(context, text, size, bold = true, color = fg).apply {
        background = rounded(context, bg, radius)
        val h = dp(context, hPad)
        val v = dp(context, vPad)
        setPadding(h, v, h, v)
    }

    fun vertical(context: Context): LinearLayout =
        LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun horizontal(context: Context): LinearLayout =
        LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    fun iconBubble(
        context: Context,
        iconRes: Int,
        fillColor: Int,
        tintColor: Int = Palette.TEXT,
        sizeDp: Int = 40,
        iconDp: Int = 20
    ): FrameLayout {
        val frame = FrameLayout(context).apply {
            background = circle(fillColor)
            layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
        }
        val iconSize = dp(context, iconDp)
        frame.addView(
            ImageView(context).apply {
                setImageResource(iconRes)
                setColorFilter(tintColor)
                layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            }
        )
        return frame
    }

    fun actionButton(
        context: Context,
        text: String,
        iconRes: Int?,
        bg: Int,
        fg: Int = Palette.TEXT,
        onClick: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(context, bg, 12)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            isClickable = true
            setOnClickListener { onClick() }
        }
        if (iconRes != null) {
            row.addView(
                ImageView(context).apply {
                    setImageResource(iconRes)
                    setColorFilter(fg)
                    layoutParams = LinearLayout.LayoutParams(dp(context, 16), dp(context, 16))
                }
            )
        }
        row.addView(
            label(context, text, 13, bold = true, color = fg).apply {
                if (iconRes != null) {
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.leftMargin = dp(context, 6)
                    layoutParams = lp
                }
            }
        )
        return row.also { pressEffect(it) }
    }

    /** Round back button that stays in the bottom-left corner on top of scrollable content. */
    fun floatingBack(activity: Activity, onBack: () -> Unit): ImageView = ImageView(activity).apply {
        setImageResource(R.drawable.ic_back)
        setColorFilter(Palette.TEXT)
        background = rounded(activity, Palette.SURFACE, 24, Palette.BORDER)
        elevation = dp(activity, 6).toFloat()
        val pad = dp(activity, 12)
        setPadding(pad, pad, pad, pad)
        contentDescription = activity.getString(R.string.back_desc)
        isClickable = true
        setOnClickListener { onBack() }
        pressEffect(this)
    }

    fun floatingBackParams(activity: Activity): FrameLayout.LayoutParams {
        val margin = dp(activity, 16)
        return FrameLayout.LayoutParams(dp(activity, 48), dp(activity, 48), Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = margin
            bottomMargin = margin
        }
    }

    /** Adds press scale and a ripple (when the clickable view has a background). Safe to call again after a background swap. */
    fun pressEffect(view: View) {
        if (view.getTag(R.id.effect_applied) == null) {
            view.setTag(R.id.effect_applied, true)
            if (view.isClickable && view !is CompoundButton && view !is EditText && view !is Spinner) {
                view.setOnTouchListener { v, event ->
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> if (v.isEnabled) {
                                v.animate().cancel()
                                v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80).start()
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                v.animate().cancel()
                                v.animate().scaleX(1f).scaleY(1f).setDuration(150)
                                    .setInterpolator(DecelerateInterpolator(1.5f)).start()
                            }
                        }
                    }
                    false
                }
            }
        }
        rippleify(view)
    }

    private fun rippleify(view: View) {
        val bg = view.background ?: return
        if (bg is RippleDrawable) return
        val mask = (bg.constantState?.newDrawable()?.mutate() as? GradientDrawable)?.apply {
            setColor(Color.BLACK)
        }
        val ripple = if (Palette.isDark) {
            Color.argb(0x33, 0xFF, 0xFF, 0xFF)
        } else {
            Color.argb(0x26, 0x11, 0x11, 0x11)
        }
        view.background = RippleDrawable(ColorStateList.valueOf(ripple), bg, mask)
    }

    /** Recursively wires [pressEffect] onto every clickable view in the tree. */
    fun enhanceClicks(root: View) {
        if (root.isClickable) pressEffect(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) enhanceClicks(root.getChildAt(i))
        }
    }

    /** Staggered fade + slide-up for freshly rendered content. */
    fun reveal(container: ViewGroup, staggerMs: Long = 28L, maxStagger: Int = 8) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val shift = dp(container.context, 14).toFloat()
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            child.animate().cancel()
            child.alpha = 0f
            child.translationY = shift
            child.animate().alpha(1f).translationY(0f)
                .setStartDelay(minOf(i, maxStagger) * staggerMs)
                .setDuration(230L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    /** Infinite gentle alpha pulse; cancelled automatically when the view leaves the window. */
    fun pulse(view: View, minAlpha: Float = 0.45f) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val anim = ObjectAnimator.ofFloat(view, View.ALPHA, 1f, minAlpha).apply {
            duration = 750L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        cancelOnDetach(view, anim)
        anim.start()
    }

    /** Infinite rotation for progress indicators such as the header refresh icon. */
    fun spin(view: View) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val anim = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, 360f).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        cancelOnDetach(view, anim)
        anim.start()
    }

    /** Quick overshoot pop for the selected bottom-navigation icon. */
    fun pop(view: View) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        view.animate().cancel()
        view.scaleX = 0.72f
        view.scaleY = 0.72f
        view.animate().scaleX(1f).scaleY(1f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .start()
    }

    private fun cancelOnDetach(view: View, animator: Animator) {
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                animator.cancel()
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }

    fun applyLightStatusBar(activity: Activity) {
        val view = activity.window.decorView
        val lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        view.systemUiVisibility = if (Palette.isDark) {
            view.systemUiVisibility and lightFlags.inv()
        } else {
            view.systemUiVisibility or lightFlags
        }
        activity.window.statusBarColor = Palette.BACKGROUND
        activity.window.navigationBarColor = Palette.BACKGROUND
    }
}

fun View.marginTop(dp: Int, context: Context) {
    val params = layoutParams as? LinearLayout.LayoutParams
        ?: LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    params.topMargin = Ui.dp(context, dp)
    layoutParams = params
}
