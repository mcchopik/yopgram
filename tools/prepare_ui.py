"""Connect the shared iOS presentation to the pinned Android UI components."""


def prepare_ui(root, java, replace):
    ui = java + 'org/telegram/ui/'
    ext = java + 'com/exteragram/messenger/'

    def component(name):
        path = (ext + name[1:] if name.startswith('@') else ui + name) + '.java'
        source = (root / path).read_text()
        start = source.index('package ')
        package = source[start:source.index(';', start) + 1]
        replace(path, package, package + '\n\nimport org.telegram.ui.Components.yopgram.IosStyle;')
        return path

    def touch(path, anchor, dispatch=None, draw=False):
        body = 'private final IosStyle.Touch yopgramTouch = new IosStyle.Touch();\n\n    '
        if dispatch:
            replace(path, dispatch, 'yopgramTouch.observe(this, ev);\n        ' + dispatch)
        else:
            body += '''@Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        yopgramTouch.observe(this, event);
        return super.dispatchTouchEvent(event);
    }

    '''
        if draw:
            replace(path, 'public void draw(@NonNull Canvas canvas) {\n\n\n        super.draw(canvas);',
                    'public void draw(@NonNull Canvas canvas) {\n        super.draw(canvas);\n        yopgramTouch.draw(this, canvas);')
        else:
            body += '''@Override public void draw(android.graphics.Canvas canvas) {
        super.draw(canvas);
        yopgramTouch.draw(this, canvas);
    }

    '''
        replace(path, anchor, body + anchor)

    config = ext + 'ExteraConfig.kt'
    for setting, condition, op in [('springAnimations', '== TransitionAnimation.SPRING', '||'),
                                   ('springSwipeback', '!= TransitionAnimation.DEFAULT', '||'),
                                   ('aospTransitions', '== TransitionAnimation.AOSP', '&&')]:
        prefix = f'val {setting} get() = '
        ios = ('!' if op == '&&' else '') + 'org.telegram.messenger.YopgramConfig.ios()'
        replace(config, prefix + 'transitionAnimation ' + condition,
                f'{prefix}{ios} {op} transitionAnimation {condition}')
    replace(config, 'fun getSectionRadiusDp(): Int = sanitizeSectionRadius(sectionRadius).roundToInt()',
            'fun getSectionRadiusDp(): Int = if (org.telegram.messenger.YopgramConfig.ios()) 16 else sanitizeSectionRadius(sectionRadius).roundToInt()')

    path = component('ActionBar/ActionBarLayout')
    replace(path, 'private static final float SPRING_ROUTE_MIN_SCALE = 0.85f;',
            'private static float routeScale() { return IosStyle.enabled() ? 1f : 0.85f; }')
    replace(path, 'SPRING_ROUTE_MIN_SCALE', 'routeScale()', 6)
    replace(path, ' * 0.35f', ' * (IosStyle.enabled() ? 0.30f : 0.35f)', 5)
    replace(path, 'SPRING_STIFFNESS);', 'IosStyle.enabled() ? IosStyle.ROUTE_STIFFNESS : SPRING_STIFFNESS);', 3)
    replace(path, 'springForce.setDampingRatio(1f);', 'springForce.setDampingRatio(IosStyle.enabled() ? 0.85f : 1f);', 2)
    replace(path, 'predictiveBackAnimation.getScrimAlpha(Theme.isCurrentThemeDark()) * opacity',
            '(IosStyle.enabled() ? 25.5f : predictiveBackAnimation.getScrimAlpha(Theme.isCurrentThemeDark())) * opacity')
    replace(path, 'ExteraConfig.getSpringSwipeback() ? 0x66 : 120', 'IosStyle.enabled() ? 25.5f : ExteraConfig.getSpringSwipeback() ? 0x66 : 120')
    replace(path, ', 0, 0.8f);', ', 0, IosStyle.enabled() ? 1f : 0.8f);', 2)
    replace(path, '.setDampingRatio(0.6f));', '.setDampingRatio(IosStyle.menus() ? .82f : .6f));', 2)
    replace(path, '0.5f + animationProgress * 0.5f;', 'IosStyle.menus() ? .88f + animationProgress * .12f : .5f + animationProgress * .5f;')
    replace(path, '0.5f + (1f - animationProgress) * 0.5f;', 'IosStyle.menus() ? 1f - animationProgress * .12f : .5f + (1f - animationProgress) * .5f;')

    path = component('ActionBar/Theme')
    replace(path, 'return getColorFromTable(currentColors, key, isDefault);', '''int raw = getColorFromTable(currentColors, key, isDefault);
        if (currentTheme != null && currentTheme.currentAccentId == 0 && IosStyle.enabled()
                && ("Night".equals(currentTheme.name) || "Dark Blue".equals(currentTheme.name))) {
            return IosStyle.darkColor(key, raw);
        }
        return raw;''')
    replace(path, 'return getDefaultColor(key);\n            }\n        }\n        int index = currentColors.indexOfKey(key);',
            '''int fallback = getDefaultColor(key);
                return IosStyle.enabled() ? IosStyle.lightColor(key, fallback) : fallback;
            }
        }
        int index = currentColors.indexOfKey(key);''')
    for name in ('ActionBar/ActionBar', 'ActionBar/SimpleActionBar', 'DialogsActivity', 'PhotoViewer'):
        path = component(name)
        before = 'ExteraConfig.getCenterTitle()'
        replace(path, before, '(IosStyle.enabled() || ExteraConfig.getCenterTitle())', (root / path).read_text().count(before))
    path = ui + 'ActionBar/ActionBar.java'
    touch(path, 'public ActionBar(Context context) {', 'return super.dispatchTouchEvent(ev);', True)
    replace(path, 'backButtonImageView.setImageResource(resource);',
            'backButtonImageView.setImageResource(IosStyle.enabled() && resource == R.drawable.ic_ab_back ? R.drawable.yopgram_chevron : resource);')
    replace(path, 'titleTextView[i].setTextSize(glassMode ?', 'titleTextView[i].setTextSize(IosStyle.enabled() ? 17 : glassMode ?', 3)
    path = ui + 'ActionBar/SimpleActionBar.java'
    touch(path, 'public SimpleActionBar(Context context, Theme.ResourcesProvider resourcesProvider) {')
    replace(path, 'public void setBackButtonImage(int resId) {', '''public void setBackButtonImage(int resId) {
        if (IosStyle.enabled() && resId == R.drawable.ic_ab_back) resId = R.drawable.yopgram_chevron;''')
    path = component('ActionBar/BackDrawable')
    replace(path, 'float rotation = currentRotation;', '''float rotation = currentRotation;
        if (IosStyle.enabled() && !alwaysClose) {
            if (org.telegram.messenger.LocaleController.isRTL) canvas.scale(-1f, 1f);
            float start = AndroidUtilities.dpf2(-4.5f - 2.5f * rotation);
            float end = AndroidUtilities.dpf2(4f + 3f * rotation);
            float height = AndroidUtilities.dpf2(8.5f - 1.5f * rotation);
            paint.setStrokeWidth(AndroidUtilities.dpf2(2.7f - .7f * rotation));
            canvas.drawLine(start, height * rotation, end, -height, paint);
            canvas.drawLine(start, -height * rotation, end, height, paint);
            paint.setStrokeWidth(AndroidUtilities.dp(2));
            canvas.restore();
            return;
        }''')

    path = component('MainTabsLayout')
    touch(path, 'public MainTabsLayout(Context context, Theme.ResourcesProvider resourcesProvider) {',
          'if (swipeSelectionEnabled) {')
    replace(path, '.setStiffness(250)', '.setStiffness(IosStyle.enabled() ? 510f : 250f)', 2)
    replace(path, '.setDampingRatio(0.25f)', '.setDampingRatio(IosStyle.enabled() ? .74f : .25f)', 2)
    replace(path, 'Math.max(dp(24), AndroidUtilities.getPixelsInCM(0.3f, true))',
            'IosStyle.enabled() ? ViewConfiguration.get(getContext()).getScaledTouchSlop() : Math.max(dp(24), AndroidUtilities.getPixelsInCM(0.3f, true))')
    for name, prop in [('tabs/MainTabsUiHelper', 'NewNavigationBarStyle'), ('ChatHeaderUiHelper', 'NewChatHeaderStyle')]:
        path = component('@utils/ui/' + name)
        replace(path, f'return ExteraConfig.get{prop}();', f'return !IosStyle.enabled() && ExteraConfig.get{prop}();')
    replace(path, 'if (material3Style) {\n            actionBar.setDrawGlassMiddlePill(false);',
            '''if (IosStyle.enabled()) {
            actionBar.setCenterTitleAndGlass(true);
            actionBar.setDrawGlassMiddlePill(true);
        } else if (material3Style) {
            actionBar.setDrawGlassMiddlePill(false);''')
    path = component('Components/ChatAvatarContainer')
    replace(path, 'titleTextView.setTextSize(18);', 'titleTextView.setTextSize(IosStyle.enabled() ? 17 : 18);')
    path = component('Components/ChatActivityEnterView')
    touch(path, 'private static class SlowModeBtn extends FrameLayout {')
    replace(path, 'messageEditText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);',
            'messageEditText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, IosStyle.enabled() ? 17 : 18);')
    path = component('ActionBar/BottomSheet')
    replace(path, 'titleView.setGravity(Gravity.CENTER_VERTICAL);',
            'titleView.setGravity(IosStyle.enabled() ? Gravity.CENTER : Gravity.CENTER_VERTICAL);')
    replace(path, 'titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);',
            'titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, IosStyle.enabled() ? 17 : 20);')
    replace(path, 'public int openDuration = 400;', 'public int openDuration = IosStyle.menus() ? 360 : 400;')
    replace(path, 'public Interpolator openInterpolator = CubicBezierInterpolator.EASE_OUT_QUINT;',
            'public Interpolator openInterpolator = IosStyle.menus() ? IosStyle.ENTER : CubicBezierInterpolator.EASE_OUT_QUINT;')
    replace(path, 'currentSheetAnimation.setInterpolator(CubicBezierInterpolator.EASE_OUT);',
            'currentSheetAnimation.setInterpolator(IosStyle.menus() ? IosStyle.EXIT : CubicBezierInterpolator.EASE_OUT);', 2)
    path = component('ActionBar/AlertDialog')
    replace(path, 'topAnimationIsNew ? Gravity.CENTER_HORIZONTAL', '(topAnimationIsNew || IosStyle.enabled()) ? Gravity.CENTER_HORIZONTAL', 5)
    replace(path, 'titleTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);',
            'titleTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, IosStyle.enabled() ? 17 : 20);')
    replace(path, 'messageTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);',
            'messageTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, IosStyle.enabled() ? 15 : 16);')
    path = component('ActionBar/ActionBarPopupWindow')
    touch(path, 'public ActionBarPopupWindowLayout(Context context) {')
    replace(path, 'windowAnimatorSet.setDuration(150 + 16 * visibleCount);', '''windowAnimatorSet.setDuration(IosStyle.menus() ? 290 : 150 + 16 * visibleCount);
        if (IosStyle.menus()) windowAnimatorSet.setInterpolator(IosStyle.ENTER);''', 2)
    path = component('@utils/chats/GlassMenuHelper')
    replace(path, 'setRadius(dp(MENU_RADIUS_DP))', 'setRadius(dp(IosStyle.menus() ? 20 : MENU_RADIUS_DP))')
    replace(path, 'isDark ? 0.85f : 0.825f', 'IosStyle.menus() ? (isDark ? .72f : .68f) : isDark ? .85f : .825f')
    path = component('ChatActivity')
    replace(path, 'view = new ChatMessageCell(mContext, currentAccount, true, sharedResources, themeDelegate);',
            'view = IosStyle.enabled() ? new org.telegram.ui.Cells.IosChatMessageCell(mContext, currentAccount, true, sharedResources, themeDelegate) : new ChatMessageCell(mContext, currentAccount, true, sharedResources, themeDelegate);')
    replace(path, 'chatListView.setOnItemLongClickListener(onItemLongClickListener);',
            'chatListView.setOnItemLongClickListener(onItemLongClickListener, IosStyle.holdDuration());', 2)
    replace(path, 'return child != null && (child == backgroundView',
            'return child != null && (child == backgroundView || child == yopgramSnowView')
    replace(path, 'scrimAnimatorSet.setInterpolator(CubicBezierInterpolator.DEFAULT);',
            'scrimAnimatorSet.setInterpolator(IosStyle.menus() ? (enable ? IosStyle.ENTER : IosStyle.EXIT) : CubicBezierInterpolator.DEFAULT);')
    replace(path, 'scrimAnimatorSet.setDuration(enable ? 150 : 220);',
            'scrimAnimatorSet.setDuration(IosStyle.menus() ? (enable ? 285 : 175) : (enable ? 150 : 220));')
    replace(path, 'keepScrimPopupAboveKeyboard(scrimPopupWindow);\n                if (isReactionsAvailableFinal',
            '''keepScrimPopupAboveKeyboard(scrimPopupWindow);
                if (IosStyle.menus() && org.telegram.ui.Components.ExpressiveScrollAnimator.animationsEnabled(chatListView.getContext())) {
                    View panel = scrimPopupWindow.getContentView();
                    panel.setPivotX(panel.getMeasuredWidth() * (finalPopupX > dp(24) ? .83f : .17f));
                    panel.setPivotY(dp(24));
                    panel.setScaleX(.88f);
                    panel.setScaleY(.88f);
                    panel.animate().scaleX(1).scaleY(1).setDuration(300).setInterpolator(IosStyle.ENTER).start();
                }
                if (isReactionsAvailableFinal''')

    path = component('recyclerview/ChatListItemAnimator')
    replace(path, 'public static final long DEFAULT_DURATION = 250;', '''public static final long DEFAULT_DURATION = 250;
    public static long messageDuration() { return IosStyle.enabled() ? 310 : DEFAULT_DURATION; }''')
    replace(path, 'public static final Interpolator DEFAULT_INTERPOLATOR = new CubicBezierInterpolator(',
            '''public static final Interpolator DEFAULT_INTERPOLATOR = ChatListItemAnimator::interpolateMessage;
    private static float interpolateMessage(float value) {
        return (IosStyle.enabled() ? IosStyle.ENTER : androidMessageCurve).getInterpolation(value);
    }
    private static final Interpolator androidMessageCurve = new CubicBezierInterpolator(''')
    replace(path, 'return DEFAULT_DURATION;', 'return messageDuration();', 2)
    replace(path, 'animatorSet.setDuration(DEFAULT_DURATION);', 'animatorSet.setDuration(messageDuration());')
    for name, count in [('ChatActivity', 4), ('Components/ChatActivityEnterView', 2), ('TextMessageEnterTransition', 1)]:
        replace(ui + name + '.java', 'ChatListItemAnimator.DEFAULT_DURATION', 'ChatListItemAnimator.messageDuration()', count)
    path = component('VoiceMessageEnterTransition')
    replace(path, 'animator.setDuration(220);', 'animator.setDuration(IosStyle.enabled() ? org.telegram.ui.recyclerview.ChatListItemAnimator.messageDuration() : 220);')
    replace(path, 'float progress = CubicBezierInterpolator.DEFAULT.getInterpolation(moveProgress);',
            'float progress = (IosStyle.enabled() ? IosStyle.ENTER : CubicBezierInterpolator.DEFAULT).getInterpolation(moveProgress);')

    path = component('@utils/ui/material/SwitchUiHelper')
    replace(path, 'return ExteraConfig.getNewSwitchStyle();', 'return IosStyle.enabled() || ExteraConfig.getNewSwitchStyle();')
    replace(path, 'final float restingRadius = lerp', '''if (IosStyle.enabled()) {
            float radius = scaled(13.8f);
            float stretch = scaled(2f) * Math.max(pressedProgress, 4 * progress * (1 - progress));
            out.set(centerX - radius - stretch, centerY - radius, centerX + radius + stretch, centerY + radius);
            return;
        }
        final float restingRadius = lerp''')
    replace(path, '.setDampingRatio(MATERIAL3_THUMB_SPRING_DAMPING_RATIO)',
            '.setDampingRatio(IosStyle.enabled() ? .84f : MATERIAL3_THUMB_SPRING_DAMPING_RATIO)')
    path = component('Components/Switch')
    for key, value in [('trackColor', '(Theme.isCurrentThemeDark() ? 0xff39393d : 0xffdedee3)'),
                       ('trackCheckedColor', '0xff34c759'), ('unselectedThumbColor', '0xffffffff'), ('selectedThumbColor', '0xffffffff')]:
        prefix = f'final int {key} = processColor('
        replace(path, prefix, prefix + f'IosStyle.enabled() ? {value} : ')
    replace(path, 'float outlineAlpha = 1f - colorProgress;', 'float outlineAlpha = IosStyle.enabled() ? 0 : 1f - colorProgress;')

    path = component('@utils/ui/ProfileUiHelper')
    replace(path, 'return ExteraConfig.getNewProfileActionsStyle();', 'return IosStyle.profile() || ExteraConfig.getNewProfileActionsStyle();')
    path = component('Components/ProfileActionsView')
    touch(path, 'public ProfileActionsView(Context context, int targetHeight, Theme.ResourcesProvider resourcesProvider) {')
    replace(path, 'containerRadius = ProfileUiHelper.getCornerRadius(pressProgress);', '''if (IosStyle.profile()) {
                float radius = Math.min(width, container.height()) * .5f * (1f - .08f * pressProgress);
                float cy = container.centerY();
                container.set(cx - radius, cy - radius, cx + radius, cy + radius);
                containerRadius = radius;
            } else {
                containerRadius = ProfileUiHelper.getCornerRadius(pressProgress);
            }''')
    path = component('ProfileActivity')
    replace(path, 'private class TopView extends FrameLayout {', '''private class TopView extends FrameLayout {
        private final org.telegram.ui.Components.yopgram.PortraitGlass portrait = new org.telegram.ui.Components.yopgram.PortraitGlass();''')
    replace(path, 'if (hasEmoji && !capturing) {', '''if (IosStyle.profile() && avatarImage != null && y1 > height) {
                    portrait.draw(this, canvas, avatarImage.getImageReceiver().getBitmap(), y1, false);
                }
                if (hasEmoji && !capturing) {''')
    replace(path, 'animatorSet.setDuration(playProfileAnimation == 2 ? 250 : 180);',
            'animatorSet.setDuration(IosStyle.profile() ? 340 : playProfileAnimation == 2 ? 250 : 180);')
    replace(path, 'animatorSet.setInterpolator(playProfileAnimation == 2 ?', 'animatorSet.setInterpolator(IosStyle.profile() ? IosStyle.ENTER : playProfileAnimation == 2 ?')

    path = component('VoIPFragment')
    replace(path, 'private VoIpCoverView voIpCoverView;', 'private VoIpCoverView voIpCoverView;\n    private View yopgramCallBackdrop;')
    anchor = 'frameLayout.addView(gradientLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));'
    replace(path, anchor, anchor + '''
        if (IosStyle.calls()) {
            yopgramCallBackdrop = new View(context) {
                private final org.telegram.ui.Components.yopgram.PortraitGlass glass = new org.telegram.ui.Components.yopgram.PortraitGlass();
                @Override protected void onDraw(Canvas canvas) {
                    if (callingUserPhotoViewMini != null) glass.draw(this, canvas, callingUserPhotoViewMini.portrait(), getHeight(), true);
                }
            };
            yopgramCallBackdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            frameLayout.addView(yopgramCallBackdrop, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }''')
    replace(path, 'buttonsLayout = new VoIPButtonsLayout(context);', '''buttonsLayout = new VoIPButtonsLayout(context);
        if (yopgramCallBackdrop != null) {
            buttonsLayout.setPortrait(callingUserPhotoViewMini);
            callingUserPhotoViewMini.onPortraitChange = () -> {
                yopgramCallBackdrop.invalidate();
                buttonsLayout.invalidate();
            };
        }''')
    replace(path, 'voIpCoverView.setState(isVideoMode);', '''voIpCoverView.setState(isVideoMode);
        if (yopgramCallBackdrop != null) {
            yopgramCallBackdrop.setVisibility(isVideoMode ? View.GONE : View.VISIBLE);
            buttonsLayout.setPortrait(isVideoMode ? null : callingUserPhotoViewMini);
        }''')
    replace(path, 'buttonsLayout.getLayoutParams()).bottomMargin = lastInsets.getSystemWindowInsetBottom();',
            'buttonsLayout.getLayoutParams()).bottomMargin = lastInsets.getSystemWindowInsetBottom() + (IosStyle.calls() ? dp(12) : 0);')
    replace(path, 'callingUserTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28);',
            'callingUserTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, IosStyle.calls() ? 30 : 28);')
    for button in ('bottomSpeakerBtn', 'bottomVideoBtn', 'bottomMuteBtn', 'bottomEndCallBtn'):
        replace(path, button + '.setTranslationY(AndroidUtilities.dp(100));',
                f'''{button}.setTranslationY(AndroidUtilities.dp(IosStyle.calls() ? 40 : 100));
        if (IosStyle.calls()) {button}.animate().setInterpolator(IosStyle.ENTER);''')
    path = ui + 'Components/voip/ImageWithWavesView.java'
    replace(path, 'backupImageView = new BackupImageView(context);', '''backupImageView = new BackupImageView(context) {
            private int generation;
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (onPortraitChange == null) return;
                android.graphics.Bitmap bitmap = getImageReceiver().getBitmap();
                int next = bitmap == null || bitmap.isRecycled() ? 0 : bitmap.getGenerationId();
                if (generation != next) {
                    generation = next;
                    onPortraitChange.run();
                }
            }
        };''')
    replace(path, 'private final BackupImageView backupImageView;', '''private final BackupImageView backupImageView;
    public Runnable onPortraitChange;
    public android.graphics.Bitmap portrait() { return backupImageView.getImageReceiver().getBitmap(); }''')
    path = component('Components/voip/VoIPButtonsLayout')
    touch(path, 'public VoIPButtonsLayout(@NonNull Context context) {', 'return super.dispatchTouchEvent(ev);')
    replace(path, 'private int childSize = 68;', '''private int childSize = 68;
    private ImageWithWavesView portrait;
    private org.telegram.ui.Components.yopgram.PortraitGlass glass;

    public void setPortrait(ImageWithWavesView photo) {
        portrait = photo;
        if (glass == null) glass = new org.telegram.ui.Components.yopgram.PortraitGlass();
        invalidate();
    }

    @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
        if (glass != null && visibleChildCount > 0) glass.drawTray(this, canvas, portrait == null ? null : portrait.portrait());
        super.dispatchDraw(canvas);
    }''')
    replace(path, 'childPadding = (width / getChildCount() - childWidth) / 2;', '''int slots = Math.max(1, glass == null ? getChildCount() : visibleChildCount);
        childWidth = Math.min(childWidth, width / slots);
        childPadding = (width / slots - childWidth) / 2;''')
    replace(path, 'int startFrom = (int)', 'int startFrom = glass != null ? 0 : (int)')
    replace(path, 'visibleChildCount > 0 ? (getMeasuredWidth()', 'visibleChildCount > 1 ? (getMeasuredWidth()')
    replace(path, 'int h = Math.max(maxChildHeigth, AndroidUtilities.dp(80));',
            'int h = Math.max(maxChildHeigth, AndroidUtilities.dp(80)) + (glass != null ? AndroidUtilities.dp(16) : 0);')
    replace(path, 'child.layout(startFrom + childPadding, 0, startFrom + childPadding + child.getMeasuredWidth(), child.getMeasuredHeight());',
            '''int inset = glass != null ? AndroidUtilities.dp(8) : 0;
                    child.layout(startFrom + childPadding, inset, startFrom + childPadding + child.getMeasuredWidth(), inset + child.getMeasuredHeight());''')
    path = component('Components/voip/AcceptDeclineView')
    replace(path, 'acceptDrawable.setColor(0xFF40C749);', 'acceptDrawable.setColor(IosStyle.calls() ? 0xff34c759 : 0xFF40C749);')
    replace(path, 'declineDrawable.setColor(0xFFF01D2C);', 'declineDrawable.setColor(IosStyle.calls() ? 0xffff3b30 : 0xFFF01D2C);', 2)
    replace(path, 'textPaint.setTextSize(dp(11));', 'textPaint.setTextSize(dp(IosStyle.calls() ? 13 : 11));')

    path = component('LoginActivity')
    replace(path, 'keyboardOffset -= measureKeyboardHeight();', 'keyboardOffset = Math.max(0, keyboardOffset - measureKeyboardHeight());')
    replace(path, 'return /*AndroidUtilities.displaySize.x > AndroidUtilities.displaySize.y || AndroidUtilities.isTablet() || */ AndroidUtilities.isAccessibilityTouchExplorationEnabled();',
            '''return AndroidUtilities.isAccessibilityTouchExplorationEnabled()
                || AndroidUtilities.displaySize.y < dp(CustomPhoneKeyboardView.KEYBOARD_HEIGHT_DP + 360);''')
    replace(path, 'scrollView.setFillViewport(true);', '''scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setClipToPadding(false);''')
    replace(path, 'int childHeight = height - params.topMargin + AndroidUtilities.dp(16);',
            'int childHeight = Math.max(0, height - params.topMargin + AndroidUtilities.dp(16));')
    replace(path, 'keyboardLinearLayout.addView(slideViewsContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));',
            '''slideViewsContainer.setMinimumHeight(dp(350));
        keyboardLinearLayout.addView(slideViewsContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));''')
    replace(path, 'rectangle.bottom += AndroidUtilities.dp(40);', '''rectangle.bottom += AndroidUtilities.dp(80);
                } else if (!isCustomKeyboardVisible()) {
                    rectangle.bottom += dp(76);''')
    replace(path, 'backButtonView.setImageResource(R.drawable.ic_ab_back);',
            'backButtonView.setImageResource(IosStyle.enabled() ? R.drawable.yopgram_chevron : R.drawable.ic_ab_back);')
    replace(path, 'pagesAnimation.setInterpolator(new AccelerateDecelerateInterpolator());',
            'pagesAnimation.setInterpolator(IosStyle.enabled() ? IosStyle.ENTER : new AccelerateDecelerateInterpolator());')
    replace(path, 'newView.setX(back ? -AndroidUtilities.displaySize.x : AndroidUtilities.displaySize.x);',
            'newView.setTranslationX((back ? -1 : 1) * Math.max(1, slideViewsContainer.getWidth()));')
    replace(path, 'outView.setX(0);', 'outView.setTranslationX(0);')
    replace(path, 'View.TRANSLATION_X, back ? AndroidUtilities.displaySize.x : -AndroidUtilities.displaySize.x)',
            'View.TRANSLATION_X, (back ? 1 : -1) * Math.max(1, slideViewsContainer.getWidth()))')
