package fr.seb.pixeb;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Écran de CarXride : trois onglets (Accueil, Notice, Paramètres) et une barre de navigation en bas.
 * Affichage en portrait uniquement.
 */
public class MainActivity extends Activity {

    // Couleurs : fond presque noir, vert = relié, orange = à faire
    private static final int BG = Color.parseColor("#0B0E12");
    private static final int CARD = Color.parseColor("#161C23");
    private static final int FIELD = BG;
    private static final int BORDER = Color.parseColor("#252D36");
    private static final int INK = Color.parseColor("#F2F5F7");
    private static final int MUTE = Color.parseColor("#A9B4BF");
    private static final int GREEN = RingView.OK;
    private static final int GREEN_T = Color.parseColor("#8FF0CB");
    private static final int GREEN_INK = Color.parseColor("#06281B");
    private static final int AMBER = RingView.TODO;

    private static final String AA_PKG = "com.google.android.projection.gearhead";
    private static final String[] RES_KEYS = {"auto", "480", "720", "1080"};
    private static final String[] RES_LABELS = {"Auto", "Basse", "Moyenne", "Haute"};

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private final View[] tabs = new View[3];
    private final NavIcon[] navIcons = new NavIcon[3];
    private final TextView[] navLabels = new TextView[3];

    // Accueil
    private RingView ring;
    private CarView carView;
    private final TextView[] linkState = new TextView[3];
    private TextView homeTitle, homeSub, mainBtn, carAddr, sessionTime, updText;
    private LinearLayout updBanner;
    private Updater updater;
    private android.animation.ObjectAnimator blink;
    /** Vrai si le gros bouton doit d'abord ouvrir le partage de connexion. */
    private boolean tetherFirst = false;

    // Notice
    private TextView noticeOther;

    // Paramètres
    private static final String[] MODE_KEYS = {"auto", "wireless", "server"};
    private static final int[] IDLE_MIN = {0, 5, 10, 15};
    private final TextView[] resBtns = new TextView[4], drvBtns = new TextView[2], modeBtns = new TextView[3], idleBtns = new TextView[4];
    private TextView carName, scaleTxt, sessSet, totalSet, totalShort, histTxt, vpnState, permCount;
    private StatsView stats;
    private LinearLayout perms;
    private Typeface titleFont;

    private boolean serverUp = false;

    // ================================================================== cycle de vie

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("pixeb", MODE_PRIVATE);
        if (!sp.getString("res", "720").matches("auto|480|720|1080")) sp.edit().putString("res", "720").apply();
        PixebService.loadSettings(this);
        try { titleFont = getResources().getFont(R.font.oxanium_bold); } catch (Exception e) { titleFont = Typeface.DEFAULT_BOLD; }
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = vcol();
        root.setBackgroundColor(BG);
        FrameLayout content = new FrameLayout(this);
        tabs[0] = scroll(homeTab());
        tabs[1] = scroll(noticeTab());
        tabs[2] = scroll(settingsTab());
        for (View v : tabs) content.addView(v, new FrameLayout.LayoutParams(-1, -1));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        line(root);
        root.addView(navBar());
        setContentView(root);
        // Laisse la place à la barre d'état et à la barre de navigation du téléphone.
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int top = ins.getSystemWindowInsetTop(), bottom = ins.getSystemWindowInsetBottom();
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(android.view.WindowInsets.Type.systemBars());
                top = i.top;
                bottom = i.bottom;
            }
            v.setPadding(0, top, 0, bottom);
            return ins;
        });
        root.requestApplyInsets();
        showSplash(b);

        paintRes(sp.getString("res", "720"));
        paintDriver();
        select(0);
        if (sp.getBoolean("onboarded", false)) askPermissions();
        else h.post(() -> wizard(0));
        handleAuto(getIntent());
    }

    /** Écran de démarrage de l'appli : visuel du téléphone, barre de progression (4 s), salutation et temps total. Un toucher le ferme. */
    private void showSplash(Bundle saved) {
        Intent in = getIntent();
        boolean auto = in != null && (in.getBooleanExtra("auto", false) || in.getAction() != null && in.getAction().startsWith("fr.seb.pixeb."));
        if (saved != null || auto) return;
        final FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(Color.parseColor("#0A131C"));
        // Cadre au format 9:16 du visuel, centré : la barre se place à la même hauteur sur tous les téléphones
        final FrameLayout frame = new FrameLayout(this);
        ImageView pic = new ImageView(this);
        pic.setImageResource(R.drawable.splash_phone);
        pic.setScaleType(ImageView.ScaleType.FIT_XY);
        frame.addView(pic, new FrameLayout.LayoutParams(-1, -1));
        final SplashBar bar = new SplashBar(this);
        frame.addView(bar, new FrameLayout.LayoutParams(dp(10), dp(8)));
        box.addView(frame, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        LinearLayout txt = vcol();
        txt.setGravity(Gravity.CENTER_HORIZONTAL);
        int hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        TextView hi = text(hr >= 5 && hr < 12 ? "Bonjour" : hr >= 12 && hr < 18 ? "Bonne après-midi" : "Bonsoir", 26, INK, true);
        hi.setGravity(Gravity.CENTER);
        txt.addView(hi);
        long total = PixebService.running ? PixebService.totalMs : sp.getLong("total_ms", PixebService.totalMs);
        TextView up = text("Vous avez utilisé CarXride pendant " + duration(total), 13, Color.parseColor("#9FB4C8"), false);
        up.setGravity(Gravity.CENTER);
        up.setPadding(dp(24), dp(6), dp(24), 0);
        txt.addView(up);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        tp.topMargin = dp(64);
        box.addView(txt, tp);

        addContentView(box, new FrameLayout.LayoutParams(-1, -1));
        final android.animation.ValueAnimator anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        final Runnable bye = () -> {
            anim.cancel();
            box.animate().alpha(0f).setDuration(450).withEndAction(() -> {
                if (box.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) box.getParent()).removeView(box);
            }).start();
        };
        box.post(() -> {
            int bw = box.getWidth(), bh = box.getHeight();
            int fw = bw, fh = Math.round(bw * 16f / 9f);
            if (fh > bh) { fh = bh; fw = Math.round(bh * 9f / 16f); }
            FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(fw, fh, Gravity.CENTER);
            frame.setLayoutParams(fp);
            // La barre est à 82 % de la hauteur du visuel, sur la moitié de sa largeur
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(Math.round(fw * 0.48f), dp(8), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            bp.topMargin = Math.round(fh * 0.822f);
            bar.setLayoutParams(bp);
            anim.setDuration(4000);
            anim.setInterpolator(new android.view.animation.LinearInterpolator());
            anim.addUpdateListener(a -> bar.setProgress((float) a.getAnimatedValue()));
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if (bar.getParent() != null && anim.getAnimatedFraction() >= 1f) bye.run();
                }
            });
            anim.start();
        });
        box.setOnClickListener(v -> bye.run());
    }

    private static String duration(long ms) {
        long m = ms / 60000, h = m / 60, d = h / 24;
        if (m < 1) return "moins d'une minute";
        if (h < 1) return m + " min";
        if (d < 1) return h + " h " + (m % 60) + " min";
        return d + " j " + (h % 24) + " h";
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleAuto(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updatePerms();
        tick();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Seulement l'affichage : un réglage ou une reconnexion en attente doit aller au bout, même si on quitte l'écran
        h.removeCallbacks(ticker);
        h.removeCallbacks(hideSelf);
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private final Runnable ticker = this::tick;
    private final Runnable hideSelf = () -> moveTaskToBack(true);

    private void tick() {
        refresh();
        h.removeCallbacks(ticker);
        h.postDelayed(ticker, 1500);
    }

    /** Ouverture automatique (Bluetooth de la voiture) : démarre CarXride puis repasse en arrière-plan. */
    private void handleAuto(Intent i) {
        if (i != null && "fr.seb.pixeb.STOP".equals(i.getAction())) {
            i.setAction(null);
            stopService(new Intent(this, PixebService.class));
            toast("CarXride arrêté");
            return;
        }
        if (i != null && "fr.seb.pixeb.START".equals(i.getAction())) {
            i.setAction(null);
            i.putExtra("auto", true);
        }
        if (i != null && i.getBooleanExtra("vpn_ask", false)) {
            i.removeExtra("vpn_ask");
            askVpn();
            return;
        }
        if (i == null || !i.getBooleanExtra("auto", false)) return;
        i.removeExtra("auto");
        start();
        h.postDelayed(hideSelf, 1500);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if ((req == 20 || req == 21) && res == RESULT_OK && data != null && data.getData() != null) {
            if (req == 20) exportSettings(data.getData()); else importSettings(data.getData());
            return;
        }
        if ((req == 7 || req == 8) && res == RESULT_OK) {
            PixebVpn.cancelAsk(this);
            if (PixebService.running) PixebVpn.start(this);
        }
        updatePerms();
    }

    // ================================================================== en-tête et navigation

    private View header() {
        LinearLayout row = hrow();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        logo.setBackground(round(CARD, 11));
        logo.setClipToOutline(true);
        row.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView name = title("CarXride", 21);
        name.setPadding(dp(12), 0, dp(12), 0);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        sessionTime = text("Hors ligne", 14, MUTE, true);
        row.addView(sessionTime);
        return row;
    }

    private View navBar() {
        LinearLayout nav = hrow();
        String[] labels = {"Accueil", "Notice", "Paramètres"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            LinearLayout it = vcol();
            it.setGravity(Gravity.CENTER);
            it.addView(navIcons[i] = new NavIcon(this, i), new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView lb = navLabels[i] = text(labels[i], 13, MUTE, true);
            lb.setGravity(Gravity.CENTER);
            lb.setPadding(0, dp(4), 0, 0);
            it.addView(lb);
            it.setBackground(press(null, 0));
            it.setOnClickListener(v -> select(k));
            nav.addView(it, new LinearLayout.LayoutParams(0, dp(72), 1));
        }
        return nav;
    }

    private void select(int k) {
        for (int i = 0; i < 3; i++) {
            boolean on = i == k;
            tabs[i].setVisibility(on ? View.VISIBLE : View.GONE);
            navIcons[i].setColor(on ? GREEN : MUTE);
            navLabels[i].setTextColor(on ? GREEN : MUTE);
        }
        if (k == 2) updatePerms();
    }

    // ================================================================== onglet Accueil

    private View homeTab() {
        LinearLayout col = vcol();
        col.setPadding(dp(20), dp(16), dp(20), dp(14));
        col.addView(header());

        // Bandeau « mise à jour disponible » (vérifiée au lancement)
        updBanner = hrow();
        updBanner.setPadding(dp(16), dp(8), dp(8), dp(8));
        updBanner.setBackground(round(CARD, 16));
        updText = text("", 14, INK, true);
        updText.setMaxLines(3);
        updBanner.addView(updText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView ub = action("Installer", GREEN, GREEN_INK, v -> {
            if (updater != null) updater.install();
            if (blink != null) { blink.cancel(); blink = null; updBanner.setAlpha(1f); }
            updText.setText("Téléchargement…");
        });
        updBanner.addView(ub);
        updBanner.setVisibility(View.GONE);
        col.addView(updBanner, top(14));

        // Anneau : un arc par liaison, la voiture au centre
        carView = new CarView(this);
        ring = new RingView(this, carView);
        ring.setContentDescription("État des trois liaisons");
        ring.setOnClickListener(v -> toggleService());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, 0, 1);
        rp.topMargin = dp(18);
        col.addView(ring, rp);

        homeTitle = title("", 30);
        homeTitle.setGravity(Gravity.CENTER);
        col.addView(homeTitle, top(16));
        homeSub = text("", 15, MUTE, false);
        homeSub.setGravity(Gravity.CENTER);
        homeSub.setMaxLines(3);
        col.addView(homeSub, top(4));

        // Les trois liaisons en toutes lettres
        LinearLayout three = hrow();
        String[] names = {"Partage", "Android Auto", "Voiture"};
        for (int i = 0; i < 3; i++) {
            LinearLayout b = vcol();
            b.setGravity(Gravity.CENTER);
            b.setMinimumHeight(dp(64));
            b.setPadding(dp(4), dp(8), dp(4), dp(8));
            b.setBackground(press(round(CARD, 16), 16));
            TextView n = text(names[i], 14, INK, true);
            n.setGravity(Gravity.CENTER);
            b.addView(n);
            linkState[i] = text("", 13, MUTE, false);
            linkState[i].setGravity(Gravity.CENTER);
            b.addView(linkState[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) lp.leftMargin = dp(8);
            three.addView(b, lp);
            final int k = i;
            b.setOnClickListener(v -> { if (k == 0) openTether(); else if (k == 1) openAndroidAuto(); else select(1); });
        }
        col.addView(three, top(20));

        mainBtn = title("", 20);
        mainBtn.setGravity(Gravity.CENTER);
        mainBtn.setOnClickListener(v -> {
            if (tetherFirst) openTether(); else toggleService();
        });
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, dp(64));
        mp.topMargin = dp(14);
        col.addView(mainBtn, mp);

        LinearLayout ad = hrow();
        LinearLayout at = vcol();
        at.addView(text("Adresse à ouvrir dans la voiture", 12, MUTE, false));
        carAddr = addressText();
        at.addView(carAddr, new LinearLayout.LayoutParams(-1, dp(22)));
        ad.addView(at, new LinearLayout.LayoutParams(0, -2, 1));
        TextView cp = action("Copier", CARD, GREEN_T, v -> copy(PixebService.webUrl(this)));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, dp(44));
        cl.leftMargin = dp(10);
        ad.addView(cp, cl);
        col.addView(ad, top(14));
        return col;
    }

    /** Adresse sur une ligne : la taille du texte s'adapte à la place. */
    private TextView addressText() {
        TextView t = text(PixebService.webUrl(this).substring(8), 14, INK, true);
        t.setMaxLines(1);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        return t;
    }

    // ================================================================== onglet Notice

    private View noticeTab() {
        LinearLayout col = vcol();
        col.setPadding(dp(20), dp(16), dp(20), dp(24));
        col.addView(title("Notice", 30));
        col.addView(text("Android Auto dans ta voiture, en cinq étapes.", 15, MUTE, false), top(4));

        step(col, 1, "Allume le partage de connexion", "L'arc du partage passe au vert sur l'accueil.");
        LinearLayout s2 = step(col, 2, "Connecte la voiture à ce Wi-Fi",
                "Dans les réglages Wi-Fi de la voiture, choisis le réseau du téléphone.");
        TextView warn = text("Coche l'option pour rester connecté en roulant (D), sinon le Wi-Fi se coupe dès que tu passes en D.",
                14, Color.parseColor("#FFD9A3"), false);
        warn.setLineSpacing(0, 1.15f);
        warn.setPadding(dp(14), dp(12), dp(14), dp(12));
        warn.setBackground(round(Color.parseColor("#2A2113"), 16));
        s2.addView(warn, top(10));
        step(col, 3, "Coupe AdGuard et tout autre VPN",
                "CarXride utilise un VPN local, et Android n'en accepte qu'un à la fois.");
        step(col, 4, "Démarre CarXride",
                "Android Auto se lance tout seul. La première fois, accepte sa demande sur le téléphone.");
        LinearLayout s5 = step(col, 5, "Ouvre l'adresse dans la voiture",
                "Dans le navigateur de la voiture, puis mets-la en favori (celle-ci, pas celle qui s'affiche ensuite).");
        LinearLayout box = hrow();
        box.setPadding(dp(14), dp(4), dp(4), dp(4));
        box.setBackground(round(CARD, 16));
        box.addView(addressText(), new LinearLayout.LayoutParams(0, dp(24), 1));
        box.addView(action("Copier", CARD, GREEN_T, v -> copy(PixebService.webUrl(this))));
        s5.addView(box, top(12));
        noticeOther = text("", 12, MUTE, false);
        s5.addView(noticeOther, top(6));

        LinearLayout tip = card(col, "Si ça ne marche pas", true);
        help(tip, "Android Auto ne démarre pas", "Dans ses réglages, touche 10 fois « Version » (mode développeur), puis menu ⋮ et "
                + "« Démarrer le serveur de l'unité principale ». À refaire après chaque redémarrage du téléphone.");
        help(tip, "Pas d'image dans la voiture", "Lance le diagnostic complet dans Paramètres.");
        help(tip, "Pas de son", "Le son passe par le Bluetooth de la voiture. Dans Waze, active « Volume Media ».");
        help(tip, "Gemini ou l'Assistant n'entend rien",
                "Autorise le micro et « Affichage par-dessus les apps » dans Paramètres, Autorisations.");
        return col;
    }

    private void help(LinearLayout c, String t, String d) {
        c.addView(text(t, 15, INK, true), top(12));
        TextView b = text(d, 14, MUTE, false);
        b.setLineSpacing(0, 1.15f);
        c.addView(b, top(2));
    }

    private LinearLayout step(LinearLayout col, int n, String title, String body) {
        LinearLayout row = hrow();
        row.setGravity(Gravity.TOP);
        TextView num = title(String.valueOf(n), 18);
        num.setGravity(Gravity.CENTER);
        GradientDrawable g = round(BG, 22);
        g.setStroke(dp(3), GREEN);
        num.setBackground(g);
        row.addView(num, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout c = vcol();
        c.setPadding(dp(14), 0, 0, 0);
        c.addView(text(title, 17, INK, true));
        TextView b = text(body, 15, MUTE, false);
        b.setLineSpacing(0, 1.15f);
        c.addView(b, top(4));
        row.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(row, top(24));
        return c;
    }

    // ================================================================== onglet Paramètres

    private View settingsTab() {
        LinearLayout col = vcol();
        col.setPadding(dp(20), dp(16), dp(20), dp(24));
        String vn = "1.00";
        try { vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        col.addView(title("Paramètres", 30));
        col.addView(text("Version " + vn, 15, MUTE, false), top(4));

        TextView test = title("Tester ma configuration", 18);
        test.setTextColor(GREEN_INK);
        test.setGravity(Gravity.CENTER);
        test.setBackground(press(round(GREEN, 20), 20));
        test.setOnClickListener(v -> checkSetup());
        LinearLayout.LayoutParams tsp = new LinearLayout.LayoutParams(-1, dp(60));
        tsp.topMargin = dp(20);
        col.addView(test, tsp);

        // --- Image
        LinearLayout im = card(col, "Image", false);
        segment(im, "Résolution", RES_LABELS, resBtns, k -> setRes(RES_KEYS[k]));
        LinearLayout sz = block(im);
        LinearLayout sr = hrow();
        sr.addView(text("Taille de l'interface", 16, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        scaleTxt = text(AaLink.scale + " %", 16, GREEN, true);
        sr.addView(scaleTxt);
        sz.addView(sr);
        SeekBar bar = new SeekBar(this);
        bar.setContentDescription("Taille de l'interface, 120 % conseillé");
        bar.setMax(8); // de 80 à 160 %, par pas de 10
        bar.setProgress(Math.max(0, Math.min(8, Math.round((AaLink.scale - 80) / 10f))));
        bar.setProgressTintList(ColorStateList.valueOf(GREEN));
        bar.setThumbTintList(ColorStateList.valueOf(GREEN));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(MUTE));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) { if (user) showScale(80 + v * 10); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        sz.addView(bar, new LinearLayout.LayoutParams(-1, dp(44)));
        segment(im, "Volant", new String[]{"Gauche", "Droite"}, drvBtns, this::setDriver);

        // --- Démarrage et arrêt
        LinearLayout st = card(col, "Démarrage et arrêt", false);
        carName = text("", 14, MUTE, false);
        row(st, "Véhicule Bluetooth", carName, v -> chooseCar());
        switchRow(st, "Démarrer avec le Bluetooth", "Dès que le téléphone se connecte à la voiture", "auto_start", true);
        switchRow(st, "Arrêter avec le Bluetooth", "Quand le téléphone quitte la voiture", "auto_stop", true);
        switchRow(st, "Attendre aussi la perte du Wi-Fi", "Évite les arrêts sur micro-coupure", "stop_both", true);
        segment(st, "Arrêt si la voiture n'affiche rien", new String[]{"Jamais", "5 min", "10 min", "15 min"}, idleBtns,
                k -> setIdle(IDLE_MIN[k]));
        updateCarNames();
        paintIdle();

        // --- Connexion
        LinearLayout cx = card(col, "Connexion", false);
        segment(cx, "Android Auto", new String[]{"Auto", "Sans fil", "Serveur"}, modeBtns, k -> setMode(MODE_KEYS[k]));
        paintMode();
        vpnState = switchRow(cx, "Adresse fixe pour la voiture", "VPN local, à laisser activé", "vpn", true);

        // --- Confort
        LinearLayout cf = card(col, "Confort", false);
        switchRow(cf, "Son dans la voiture", "Par le navigateur, après un premier appui sur l'écran", "audio_car", true);
        switchRow(cf, "Indicateur de qualité", "Images par seconde et retard à l'écran", "quality", false);
        switchRow(cf, "Retour haptique", "Vibre à la connexion et à la déconnexion", "haptic", true);

        // --- Suivi et aide (un appui déplie le détail)
        LinearLayout sv = card(col, "Suivi et aide", false);
        LinearLayout tr = fold(sv, "Temps et trajets", totalShort = text("", 14, MUTE, false));
        sessSet = text("", 14, INK, false);
        tr.addView(sessSet);
        totalSet = text("", 14, INK, false);
        tr.addView(totalSet, top(6));
        stats = new StatsView(this);
        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(-1, dp(120));
        svp.topMargin = dp(14);
        tr.addView(stats, svp);
        histTxt = text("", 14, INK, false);
        histTxt.setLineSpacing(0, 1.3f);
        tr.addView(histTxt, top(12));

        perms = fold(sv, "Autorisations", permCount = text("", 14, MUTE, false));
        row(sv, "Diagnostic complet", text("Autotest", 14, MUTE, false), v -> showDiag());
        row(sv, "Journal", text("", 14, MUTE, false), v -> showLog());

        LinearLayout bk = fold(sv, "Sauvegarde des réglages", text("", 14, MUTE, false));
        bk.addView(text("Pour retrouver tes réglages après un changement de téléphone.", 14, MUTE, false));
        LinearLayout br = hrow();
        br.addView(action("Exporter", FIELD, GREEN_T, v -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "CarXride-reglages.json"), 20)));
        LinearLayout.LayoutParams ipp = new LinearLayout.LayoutParams(-2, dp(44));
        ipp.leftMargin = dp(10);
        br.addView(action("Importer", FIELD, GREEN_T, v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 21)), ipp);
        bk.addView(br, top(12));

        // --- Mise à jour
        LinearLayout ver = card(col, "Mise à jour", true);
        updater = Updater.attach(this, ver, "v" + vn);
        updater.setListener((v, notes) -> {
            updText.setText("Mise à jour disponible : " + v + (notes.isEmpty() ? "" : "\n" + notes));
            updBanner.setVisibility(View.VISIBLE);
            if (blink == null) {
                blink = android.animation.ObjectAnimator.ofFloat(updBanner, "alpha", 1f, 0.35f);
                blink.setDuration(700);
                blink.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                blink.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                blink.start();
            }
        });
        return col;
    }

    // ------------------------------------------------------------------ briques des écrans

    /** Groupe : titre, puis carte arrondie. « padded » ajoute une marge en haut et en bas. */
    private LinearLayout card(LinearLayout col, String name, boolean padded) {
        col.addView(title(name, 19), top(26));
        LinearLayout c = vcol();
        c.setPadding(dp(16), dp(padded ? 4 : 2), dp(16), dp(padded ? 16 : 2));
        c.setBackground(round(CARD, 20));
        col.addView(c, top(10));
        return c;
    }

    private void line(LinearLayout c) {
        if (c.getChildCount() == 0) return;
        View v = new View(this);
        v.setBackgroundColor(BORDER);
        c.addView(v, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private LinearLayout block(LinearLayout c) {
        line(c);
        LinearLayout b = vcol();
        b.setPadding(0, dp(14), 0, dp(14));
        c.addView(b);
        return b;
    }

    private interface Pick { void at(int i); }

    /** Choix parmi quelques valeurs, dans une même barre. */
    private void segment(LinearLayout c, String name, String[] labels, TextView[] out, Pick pick) {
        LinearLayout b = block(c);
        b.addView(text(name, 16, INK, true));
        LinearLayout s = hrow();
        s.setPadding(dp(4), dp(4), dp(4), dp(4));
        s.setBackground(round(FIELD, 16));
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            TextView t = out[i] = text(labels[i], 14, MUTE, true);
            t.setGravity(Gravity.CENTER);
            t.setMaxLines(1);
            t.setOnClickListener(v -> pick.at(k));
            s.addView(t, new LinearLayout.LayoutParams(0, dp(44), 1));
        }
        b.addView(s, top(10));
    }

    private void paintOption(TextView o, boolean on) {
        o.setBackground(on ? round(GREEN, 12) : null);
        o.setTextColor(on ? GREEN_INK : Color.parseColor("#C3CCD5"));
        o.setSelected(on);
    }

    /** Ligne avec interrupteur ; toute la ligne est touchable. Renvoie le texte d'explication. */
    private TextView switchRow(LinearLayout parent, String title, String sub, String key, boolean def) {
        line(parent);
        LinearLayout r = hrow();
        r.setMinimumHeight(dp(72));
        r.setPadding(0, dp(12), 0, dp(12));
        LinearLayout l = vcol();
        l.setPadding(0, 0, dp(14), 0);
        l.addView(text(title, 16, INK, true));
        TextView st = text(sub, 14, MUTE, false);
        l.addView(st);
        r.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setContentDescription(title);
        sw.setShowText(false);
        sw.setThumbDrawable(knob());
        sw.setTrackDrawable(rail());
        sw.setSwitchMinWidth(dp(56));
        sw.setBackground(null);
        sw.setChecked(sp.getBoolean(key, def));
        sw.setOnCheckedChangeListener((b, on) -> {
            sp.edit().putBoolean(key, on).apply();
            toast(title + (on ? " : activé" : " : désactivé"));
            if (key.equals("vpn") && PixebService.running) {
                if (on) PixebVpn.start(this); else PixebVpn.stop(this);
            }
        });
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        parent.addView(r);
        return st;
    }

    private Drawable knob() {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_checked}, dot(GREEN_INK));
        s.addState(new int[0], dot(INK));
        return s;
    }

    private Drawable dot(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setSize(dp(28), dp(28));
        g.setStroke(dp(8), Color.TRANSPARENT); // marge autour du bouton (4 dp)
        return g;
    }

    private Drawable rail() {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable on = round(GREEN, 14), off = round(Color.parseColor("#3A444F"), 14);
        on.setSize(dp(56), dp(28));
        off.setSize(dp(56), dp(28));
        s.addState(new int[]{android.R.attr.state_checked}, on);
        s.addState(new int[0], off);
        return s;
    }

    /** Ligne touchable : titre, valeur et chevron. */
    private TextView row(LinearLayout parent, String name, TextView value, View.OnClickListener l) {
        line(parent);
        LinearLayout r = hrow();
        r.setMinimumHeight(dp(60));
        r.addView(text(name, 16, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        value.setGravity(Gravity.END);
        value.setMaxWidth(dp(150));
        value.setMaxLines(2);
        r.addView(value);
        TextView arrow = text("›", 20, MUTE, false);
        arrow.setPadding(dp(10), 0, 0, dp(2));
        r.addView(arrow);
        r.setOnClickListener(l);
        parent.addView(r);
        return arrow;
    }

    /** Ligne qui déplie son contenu au toucher. */
    private LinearLayout fold(LinearLayout parent, String name, TextView value) {
        LinearLayout in = vcol();
        in.setPadding(0, 0, 0, dp(16));
        in.setVisibility(View.GONE);
        final TextView[] a = new TextView[1];
        a[0] = row(parent, name, value, v -> {
            boolean open = in.getVisibility() != View.VISIBLE;
            in.setVisibility(open ? View.VISIBLE : View.GONE);
            a[0].animate().rotation(open ? 90 : 0).setDuration(150).start();
        });
        parent.addView(in);
        return in;
    }

    private TextView action(String label, int bg, int ink, View.OnClickListener l) {
        TextView b = text(label, 14, ink, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(44));
        b.setPadding(dp(16), 0, dp(16), 0);
        b.setBackground(press(round(bg, 14), 14));
        b.setOnClickListener(l);
        return b;
    }

    /** Retour visuel au toucher. */
    private Drawable press(Drawable bg, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, round(Color.WHITE, radius));
    }

    private LinearLayout.LayoutParams top(int margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(margin);
        return lp;
    }

    private void setRes(String key) {
        if (key.equals(sp.getString("res", "720"))) return;
        sp.edit().putString("res", key).apply();
        PixebService.loadSettings(this);
        paintRes(key);
        reconnect("Résolution : " + RES_LABELS[Arrays.asList(RES_KEYS).indexOf(key)]);
    }

    private void paintRes(String key) {
        for (int i = 0; i < 4; i++) {
            paintOption(resBtns[i], RES_KEYS[i].equals(key));
        }
    }

    private final Runnable scaleApply = () -> applyScale(Integer.parseInt(scaleTxt.getText().toString().replace(" %", "")));

    /** La reconnexion n'a lieu qu'une fois le réglage posé. */
    private void showScale(int n) {
        scaleTxt.setText(n + " %");
        h.removeCallbacks(scaleApply);
        h.postDelayed(scaleApply, 1200);
    }

    private void applyScale(int pct) {
        if (pct == sp.getInt("scale", 120)) return;
        sp.edit().putInt("scale", pct).apply();
        AaLink.scale = pct;
        reconnect("Taille de l'interface : " + pct + " %");
    }

    private void setDriver(int d) {
        if (d == sp.getInt("driver", 0)) return;
        sp.edit().putInt("driver", d).apply();
        AaLink.driver = d;
        paintDriver();
        reconnect("Volant à " + (d == 0 ? "gauche" : "droite"));
    }

    private void setMode(String m) {
        if (m.equals(sp.getString("aa_mode", "auto"))) return;
        sp.edit().putString("aa_mode", m).apply();
        AaLink.mode = m;
        paintMode();
        reconnect("Connexion : " + (m.equals("auto") ? "Auto" : m.equals("wireless") ? "Sans fil" : "Serveur"));
    }

    private void paintMode() {
        String m = sp.getString("aa_mode", "auto");
        for (int i = 0; i < 3; i++) paintOption(modeBtns[i], MODE_KEYS[i].equals(m));
    }

    private void setIdle(int min) {
        sp.edit().putInt("idle_stop", min).apply();
        paintIdle();
        toast(min == 0 ? "Arrêt automatique désactivé" : "Arrêt après " + min + " min sans page de la voiture");
    }

    private void paintIdle() {
        int v = sp.getInt("idle_stop", 10);
        for (int i = 0; i < 4; i++) paintOption(idleBtns[i], IDLE_MIN[i] == v);
    }

    private void paintDriver() {
        int d = sp.getInt("driver", 0);
        for (int i = 0; i < 2; i++) {
            paintOption(drvBtns[i], i == d);
        }
    }

    /** Applique un réglage vidéo : Android Auto se reconnecte si CarXride tourne. */
    private void reconnect(String what) {
        if (PixebService.running) {
            toast(what + " — reconnexion d'Android Auto");
            stopService(new Intent(this, PixebService.class));
            h.postDelayed(this::start, 1200);
        } else {
            toast(what);
        }
    }

    private void updateHistory() {
        if (histTxt == null) return;
        StringBuilder b = new StringBuilder();
        long now = System.currentTimeMillis(), wk = 7L * 24 * 3600 * 1000;
        long[] weeks = new long[8];
        long sum = 0, longest = 0;
        int count = 0;
        try {
            org.json.JSONArray a = new org.json.JSONArray(sp.getString("history", "[]"));
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("EEE d MMM  HH:mm", Locale.FRANCE);
            for (int i = a.length() - 1, n = 0; i >= 0; i--) {
                org.json.JSONObject o = a.getJSONObject(i);
                long t = o.getLong("t"), d = o.getLong("d");
                int age = (int) ((now - t) / wk);
                if (age >= 0 && age < 8) weeks[7 - age] += d;
                sum += d;
                count++;
                longest = Math.max(longest, d);
                if (n++ < 6) b.append(f.format(new java.util.Date(t))).append("  —  ").append(dur(d)).append('\n');
            }
        } catch (Exception ignored) { }
        if (stats != null) stats.setWeeks(weeks);
        histTxt.setText(count == 0 ? "Aucun trajet enregistré pour l'instant."
                : "7 derniers jours : " + dur(weeks[7]) + "\nDurée moyenne : " + dur(sum / count)
                + "  •  Plus long : " + dur(longest) + "\n\nDerniers trajets :\n" + b.toString().trim());
    }

    // ------------------------------------------------------------------ sauvegarde

    private void exportSettings(Uri u) {
        try (java.io.OutputStream o = getContentResolver().openOutputStream(u)) {
            org.json.JSONObject j = new org.json.JSONObject();
            for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                org.json.JSONObject it = new org.json.JSONObject();
                it.put("t", v instanceof Boolean ? "b" : v instanceof Integer ? "i" : v instanceof Long ? "l" : "s");
                it.put("v", String.valueOf(v));
                j.put(e.getKey(), it);
            }
            o.write(new org.json.JSONObject().put("carxride", 1).put("reglages", j).toString(2).getBytes("UTF-8"));
            toast("Réglages exportés");
        } catch (Exception e) {
            toast("Export impossible : " + e.getMessage());
        }
    }

    private void importSettings(Uri u) {
        try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            org.json.JSONObject j = new org.json.JSONObject(b.toString("UTF-8")).getJSONObject("reglages");
            SharedPreferences.Editor ed = sp.edit();
            java.util.Iterator<String> it = j.keys();
            while (it.hasNext()) {
                String k = it.next();
                org.json.JSONObject o = j.getJSONObject(k);
                String t = o.getString("t"), v = o.getString("v");
                if (t.equals("b")) ed.putBoolean(k, Boolean.parseBoolean(v));
                else if (t.equals("i")) ed.putInt(k, Integer.parseInt(v));
                else if (t.equals("l")) ed.putLong(k, Long.parseLong(v));
                else ed.putString(k, v);
            }
            ed.commit();
            toast("Réglages importés : CarXride redémarre l'écran");
            recreate();
        } catch (Exception e) {
            toast("Fichier non reconnu : " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ tester ma configuration

    private void checkSetup() {
        List<String> lines = new ArrayList<>();
        List<Runnable> fixes = new ArrayList<>();
        boolean run = PixebService.running;
        check(lines, fixes, PixebService.hotspotOn(), "Partage de connexion actif", "Partage de connexion éteint", this::openTether);
        check(lines, fixes, run ? (AaLink.serverUp && !AaLink.stuck()) : AaLink.serverUp,
                run ? "Serveur Android Auto démarré" : "Serveur Android Auto démarré (dernier état connu)",
                run ? (AaLink.stuck() ? "Android Auto bloqué : arrête puis redémarre le serveur" : "Serveur Android Auto arrêté")
                        : "Serveur Android Auto : lance CarXride pour le vérifier", this::openAndroidAuto);
        boolean vpnOn = sp.getBoolean("vpn", true);


        check(lines, fixes, granted(Manifest.permission.RECORD_AUDIO), "Micro autorisé", "Micro non autorisé (Gemini)",
                () -> askOrOpen(Manifest.permission.RECORD_AUDIO));
        check(lines, fixes, Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT),
                "Bluetooth autorisé", "Bluetooth non autorisé", () -> askOrOpen(Manifest.permission.BLUETOOTH_CONNECT));
        check(lines, fixes, Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
                "Notifications autorisées", "Notifications non autorisées", () -> askOrOpen(Manifest.permission.POST_NOTIFICATIONS));
        check(lines, fixes, Settings.canDrawOverlays(this), "Affichage par-dessus les apps autorisé",
                "Affichage par-dessus les apps non autorisé (micro au démarrage auto)", () -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) { openAppSettings(getPackageName()); }
                });
        check(lines, fixes, batteryFree(), "Batterie : CarXride non restreint", "Batterie : CarXride peut être coupé", this::askBattery);
        check(lines, fixes, !sp.getString("car_mac", "").isEmpty(), "Véhicule Bluetooth choisi",
                "Aucun véhicule Bluetooth choisi (démarrage auto)", this::chooseCar);
        int ok = 0;
        for (String l : lines) if (l.startsWith("✅")) ok++;
        new AlertDialog.Builder(this)
                .setTitle("Configuration : " + ok + " / " + lines.size() + " ✓")
                .setItems(lines.toArray(new String[0]), (d, w) -> { if (fixes.get(w) != null) fixes.get(w).run(); })
                .setPositiveButton("Fermer", null)
                .show();
    }

    private static void check(List<String> lines, List<Runnable> fixes, boolean ok, String good, String bad, Runnable fix) {
        lines.add(ok ? "✅  " + good : "⚠️  " + bad + "  ›");
        fixes.add(ok ? null : fix);
    }

    // ------------------------------------------------------------------ premier lancement

    private void wizard(int step) {
        String[] titles = {"Bienvenue dans CarXride", "Android Auto", "Ta voiture", "C'est prêt"};
        String[] texts = {
                "CarXride affiche Android Auto (Waze, Maps, musique, Gemini) sur l'écran de ta voiture, "
                        + "par le partage de connexion du téléphone et le navigateur de la voiture.\n\n"
                        + "D'abord, autorise CarXride : micro, Bluetooth, notifications.",
                "CarXride démarre Android Auto en mode sans fil, comme une voiture compatible : "
                        + "accepte simplement sa demande la première fois.\n\n"
                        + "En secours seulement (si le sans fil ne marche pas) : mode développeur d'Android Auto "
                        + "(10 appuis sur « Version »), puis menu ⋮ → « Démarrer le serveur de l'unité principale ».",
                "Choisis ta voiture dans la liste Bluetooth : CarXride démarrera tout seul quand le téléphone s'y connecte.",
                "Allume le partage de connexion, connecte la voiture à son Wi-Fi, puis ouvre dans le navigateur de la voiture "
                        + "l'adresse affichée sur l'accueil et mets-la en favori.\n\n"
                        + "« Tester ma configuration » (Paramètres) vérifie tout en un appui."};
        String[] actions = {"Autoriser", "Ouvrir Android Auto", "Choisir la voiture", "Terminer"};
        Runnable[] acts = {this::askPermissions, this::openAndroidAuto, this::chooseCar, () -> { }};
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle((step + 1) + "/4  " + titles[step])
                .setMessage(texts[step])
                .setCancelable(false)
                .setPositiveButton(actions[step], (d, w) -> {
                    acts[step].run();
                    if (step < 3) h.postDelayed(() -> wizard(step + 1), 600);
                    else sp.edit().putBoolean("onboarded", true).apply();
                });
        if (step < 3) b.setNegativeButton("Passer", (d, w) -> wizard(step + 1));
        b.show();
    }

    static String dur(long ms) {
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60;
        if (h > 0) return h + " h " + String.format(Locale.FRANCE, "%02d", m) + " min";
        return m + " min " + String.format(Locale.FRANCE, "%02d", s % 60) + " s";
    }

    private void updateCarNames() {
        String n = sp.getString("car_name", "");
        carName.setText(n.isEmpty() ? "Choisir" : n);
    }

    // ------------------------------------------------------------------ autorisations

    private boolean granted(String perm) {
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermissions() {
        List<String> p = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS))
            p.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!granted(Manifest.permission.RECORD_AUDIO)) p.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT))
            p.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (!p.isEmpty()) requestPermissions(p.toArray(new String[0]), 1);
    }

    private void askOrOpen(String perm) {
        if (!granted(perm)) requestPermissions(new String[]{perm}, 2);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        // Refus définitif : Android n'affiche plus la demande, on ouvre la fiche de l'appli.
        if (req == 2 && p.length > 0 && r.length > 0 && r[0] != PackageManager.PERMISSION_GRANTED
                && !shouldShowRequestPermissionRationale(p[0])) openAppSettings(getPackageName());
        updatePerms();
    }

    private int permAll, permOk;

    private void permRow(String label, Boolean ok, View.OnClickListener l) {
        line(perms);
        if (ok != null) { permAll++; if (ok) permOk++; }
        LinearLayout r = hrow();
        r.setMinimumHeight(dp(52));
        r.addView(text(label, 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(text(ok == null ? "Ouvrir" : ok ? "Accordée" : "À accorder", 14, ok == null ? MUTE : ok ? GREEN : AMBER, true));
        r.setOnClickListener(l);
        perms.addView(r);
    }

    /** Liste des autorisations : un appui ouvre la demande. */
    private void updatePerms() {
        updateHistory();
        if (perms == null) return;
        perms.removeAllViews();
        permAll = permOk = 0;
        permRow("Microphone", granted(Manifest.permission.RECORD_AUDIO),
                v -> askOrOpen(Manifest.permission.RECORD_AUDIO));
        permRow("Connexion Bluetooth", Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT),
                v -> askOrOpen(Manifest.permission.BLUETOOTH_CONNECT));
        permRow("Notifications", Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
                v -> askOrOpen(Manifest.permission.POST_NOTIFICATIONS));
        // L'état des notifications d'une autre appli n'est pas lisible : un appui ouvre ses réglages.
        permRow("Notifications d'Android Auto", null, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, AA_PKG));
            } catch (Exception e) { openAppSettings(AA_PKG); }
        });
        permRow("Optimisation batterie", batteryFree(), v -> askBattery());
        permRow("Localisation approximative (mode nuit)", granted(Manifest.permission.ACCESS_COARSE_LOCATION),
                v -> askOrOpen(Manifest.permission.ACCESS_COARSE_LOCATION));
        permRow("Affichage par-dessus les apps", Settings.canDrawOverlays(this), v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) { openAppSettings(getPackageName()); }
        });
        permCount.setText(permOk + " sur " + permAll);
        permCount.setTextColor(permOk == permAll ? MUTE : AMBER);
    }

    private boolean batteryFree() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void askBattery() {
        try {
            if (!batteryFree()) {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
        } catch (Exception ignored) { }
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Exception e) {
            openAppSettings(getPackageName());
        }
    }

    private void openAppSettings(String pkg) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
        } catch (Exception ignored) { }
    }

    /** Choix de la voiture parmi les appareils Bluetooth associés. */
    private void chooseCar() {
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            askOrOpen(Manifest.permission.BLUETOOTH_CONNECT);
            return;
        }
        List<String> names = new ArrayList<>(), macs = new ArrayList<>();
        try {
            android.bluetooth.BluetoothManager bm = getSystemService(android.bluetooth.BluetoothManager.class);
            for (android.bluetooth.BluetoothDevice d : bm.getAdapter().getBondedDevices()) {
                String n = d.getName();
                names.add(n == null ? d.getAddress() : n);
                macs.add(d.getAddress());
            }
        } catch (Exception e) {
            AaLink.log("Bluetooth : " + e.getMessage());
        }
        names.add("Aucun véhicule");
        macs.add("");
        new AlertDialog.Builder(this)
                .setTitle("Véhicule Bluetooth")
                .setItems(names.toArray(new String[0]), (dlg, w) -> {
                    sp.edit().putString("car_mac", macs.get(w))
                            .putString("car_name", macs.get(w).isEmpty() ? "" : names.get(w)).apply();
                    updateCarNames();
                })
                .show();
    }

    // ------------------------------------------------------------------ log

    private void showLog() {
        ScrollView sv = new ScrollView(this);
        String s = AaLink.logText();
        TextView t = text(s.isEmpty() ? "(journal vide)" : s, 11, Color.parseColor("#CBD5E1"), false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setPadding(dp(18), dp(12), dp(18), dp(12));
        sv.addView(t);
        new AlertDialog.Builder(this)
                .setTitle("Journal de diagnostic")
                .setView(sv)
                .setPositiveButton("Fermer", null)
                .setNeutralButton("Copier", (d, w) -> copy(AaLink.logText()))
                .setNegativeButton("Partager", (d, w) -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Journal CarXride")
                            .putExtra(Intent.EXTRA_TEXT, AaLink.logText());
                    startActivity(Intent.createChooser(send, "Partager le journal"));
                })
                .show();
    }

    // ------------------------------------------------------------------ diagnostic complet

    /** Lance l'autotest et affiche le résultat ligne par ligne (✔ bon, ✖ problème, • info). */
    private void showDiag() {
        ScrollView sv = new ScrollView(this);
        final TextView t = text("Test en cours…", 12, Color.parseColor("#CBD5E1"), false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setPadding(dp(18), dp(12), dp(18), dp(12));
        sv.addView(t);
        final String[] report = {""};
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Diagnostic CarXride")
                .setView(sv)
                .setPositiveButton("Fermer", null)
                .setNeutralButton("Copier", null)
                .setNegativeButton("Partager", (x, w) -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Diagnostic CarXride")
                            .putExtra(Intent.EXTRA_TEXT, report[0] + "\n\n--- Journal ---\n" + AaLink.logText());
                    startActivity(Intent.createChooser(send, "Partager le diagnostic"));
                })
                .show();
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> copy(report[0] + "\n\n--- Journal ---\n" + AaLink.logText()));
        new Thread(() -> {
            StringBuilder r = new StringBuilder();
            Runnable push = () -> { String x = r.toString(); report[0] = x; runOnUiThread(() -> t.setText(x)); };
            Diag.run(this, r, push);
            push.run();
        }, "carx-diag").start();
    }

    // ================================================================== actions

    private void start() {
        // Accord du VPN demandé ici (une fenêtre d'Android, la première fois ou après AdGuard)
        if (sp.getBoolean("vpn", true)) {
            Intent i = VpnService.prepare(this);
            if (i != null) {
                try { startActivityForResult(i, 8); } catch (Exception e) { AaLink.log("VPN : " + e.getMessage()); }
            }
        }
        try {
            startForegroundService(new Intent(this, PixebService.class));
        } catch (Exception e) { // Android peut refuser un démarrage quand l'écran est déjà quitté
            AaLink.log("démarrage refusé : " + e.getMessage());
            toast("Rouvre CarXride pour le redémarrer");
        }
    }

    /** Demande à Android l'accord pour l'adresse fixe (nécessaire après qu'un autre VPN a pris la place). */
    private void askVpn() {
        if (!sp.getBoolean("vpn", true)) return;
        Intent i = VpnService.prepare(this);
        if (i == null) {
            if (PixebService.running) PixebVpn.start(this);
            return;
        }
        try { startActivityForResult(i, 7); } catch (Exception e) { AaLink.log("VPN : " + e.getMessage()); }
    }

    private void toggleService() {
        if (PixebService.running) {
            new AlertDialog.Builder(this)
                    .setTitle("Se déconnecter ?")
                    .setMessage("Android Auto va s'arrêter sur l'écran de la voiture.")
                    .setPositiveButton("Se déconnecter", (d, w) -> {
                        stopService(new Intent(this, PixebService.class));
                        toast("CarXride arrêté");
                        h.postDelayed(this::refresh, 300);
                    })
                    .setNegativeButton("Annuler", null)
                    .show();
            return;
        } else {
            if (!PixebService.hotspotOn()) toast("Pense à activer le partage de connexion");
            start();
        }
        h.postDelayed(this::refresh, 300);
    }

    private void openTether() {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN)
                    .setClassName("com.android.settings", "com.android.settings.TetherSettings"));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
        }
    }

    /**
     * Ouvre la page des réglages d'Android Auto (sur un Pixel, Android Auto n'a pas d'icône).
     * 1. la demande standard « réglages de l'appli », 2. un écran de réglages trouvé dans Android Auto,
     * 3. la fiche de l'appli. Le journal indique l'écran ouvert.
     */
    private void openAndroidAuto() {
        List<Intent> tries = new ArrayList<>();
        tries.add(new Intent("android.intent.action.APPLICATION_PREFERENCES").setPackage(AA_PKG));
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(AA_PKG, PackageManager.GET_ACTIVITIES);
            List<android.content.pm.ActivityInfo> found = new ArrayList<>();
            if (pi.activities != null) for (android.content.pm.ActivityInfo a : pi.activities) {
                String n = a.name.toLowerCase(Locale.ROOT);
                if (a.exported && a.enabled && n.contains("setting") && !n.contains("developer")) found.add(a);
            }
            // Les écrans les plus « généraux » d'abord (le moins de mots dans le nom)
            Collections.sort(found, (x, y) -> score(x.name) - score(y.name));
            for (android.content.pm.ActivityInfo a : found) tries.add(new Intent().setClassName(AA_PKG, a.name));
        } catch (Exception ignored) { }
        Intent launch = getPackageManager().getLaunchIntentForPackage(AA_PKG);
        if (launch != null) tries.add(launch);
        tries.add(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + AA_PKG)));

        for (Intent i : tries) {
            try {
                if (i.getComponent() == null && i.resolveActivity(getPackageManager()) == null) continue;
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                String cls = i.getComponent() != null ? i.getComponent().getClassName() : i.getAction();
                AaLink.log("réglages d'Android Auto ouverts : " + cls);
                return;
            } catch (Exception ignored) { }
        }
        toast("Android Auto introuvable sur ce téléphone");
    }

    private static int score(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        int s = n.length();
        if (n.endsWith("settingsactivity")) s -= 40;
        if (n.contains("carservice") || n.contains("projection")) s -= 10;
        if (n.contains("legal") || n.contains("license") || n.contains("debug") || n.contains("feedback")) s += 100;
        return s;
    }

    private void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("CarXride", s));
        toast("Copié");
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ================================================================== rafraîchissement

    private void refresh() {
        boolean run = PixebService.running, aa = PixebService.aaConnected, hot = PixebService.hotspotOn();
        boolean seen = run && aa && PixebService.clients > 0; // la voiture affiche l'image

        // Serveur Android Auto : pas de vérification en arrière-plan (elle bloquait Android Auto).
        // L'état vient de la vraie liaison quand CarXride tourne ; sinon on garde le dernier état connu.
        serverUp = run ? (AaLink.serverUp || aa) : AaLink.serverUp;
        boolean stuck = run && AaLink.stuck();
        // Un autre VPN empêche l'adresse fixe (on laisse à CarXride le temps de poser la sienne)
        boolean other = sp.getBoolean("vpn", true) && (!run || System.currentTimeMillis() - PixebService.sessionStart > 20000) && PixebVpn.otherVpn(this);

        link(0, hot || seen ? RingView.OK : RingView.TODO, hot || seen ? "Actif" : "Éteint");
        link(1, run && aa ? RingView.OK : stuck ? RingView.TODO : RingView.OFF,
                run && aa ? "Connecté" : stuck ? "Bloqué" : "En attente");
        link(2, seen ? RingView.OK : run && aa ? RingView.TODO : RingView.OFF,
                seen ? "Page ouverte" : run && aa ? "À ouvrir" : "En attente");
        carView.setState(run && aa ? (seen ? 3 : 2) : (run || hot) ? 1 : 0);

        tetherFirst = !hot && !seen;
        String t, s;
        if (seen) { t = "Connecté"; s = "Android Auto s'affiche dans la voiture"; }
        else if (!hot) { t = "Allume le partage"; s = "La voiture en a besoin pour joindre le téléphone"; }
        else if (other) { t = "Coupe l'autre VPN"; s = "AdGuard ou un autre VPN empêche la voiture de joindre le téléphone"; }
        else if (!run) { t = "Prêt à démarrer"; s = "Le partage de connexion est allumé"; }
        else if (stuck) { t = "Android Auto bloqué"; s = AaLink.STUCK; }
        else if (!aa) { t = "Connexion…"; s = PixebService.aaStatus.isEmpty() ? "Android Auto démarre" : PixebService.aaStatus; }
        else { t = "Presque prêt"; s = "Ouvre l'adresse ci-dessous dans la voiture"; }
        set(homeTitle, t);
        set(homeSub, s);

        String b = tetherFirst ? "Allumer le partage" : run ? "Arrêter" : "Démarrer";
        if (!b.contentEquals(mainBtn.getText())) {
            mainBtn.setText(b);
            int bg = tetherFirst ? AMBER : run ? Color.parseColor("#2A323B") : GREEN;
            mainBtn.setTextColor(tetherFirst ? Color.parseColor("#2B1800") : run ? INK : GREEN_INK);
            mainBtn.setBackground(press(round(bg, 20), 20));
        }

        vpnState.setText(!sp.getBoolean("vpn", true) ? "Désactivée : la voiture ne pourra pas joindre le téléphone"
                : PixebVpn.up ? "Active : " + PixebVpn.VIP
                : other ? "Un autre VPN est actif : coupe-le" : run ? "VPN local : " + PixebVpn.state : "VPN local, à laisser activé");
        vpnState.setTextColor(PixebVpn.up ? GREEN : other || !sp.getBoolean("vpn", true) ? AMBER : MUTE);

        long total = run ? PixebService.totalMs : sp.getLong("total_ms", PixebService.totalMs);
        set(sessionTime, run ? dur(PixebService.sessionMs) : "Hors ligne");
        sessSet.setText("Session en cours : " + (run ? dur(PixebService.sessionMs) : "aucune"));
        totalSet.setText("Depuis la première utilisation : " + dur(total));
        totalShort.setText(duration(total));

        String ip = firstIp();
        noticeOther.setVisibility(ip.isEmpty() ? View.GONE : View.VISIBLE);
        noticeOther.setText("Sur un ordinateur du partage : " + PixebService.fullUrl(this, ip));
    }

    private void link(int i, int color, String label) {
        ring.setArc(i, color);
        set(linkState[i], label);
        linkState[i].setTextColor(color == RingView.OFF ? MUTE : color);
    }

    private static void set(TextView v, String s) {
        if (!s.contentEquals(v.getText())) v.setText(s);
    }

    /** Première adresse IPv4 locale (partage de connexion en priorité), avec le port. */
    private String firstIp() {
        List<String> hot = new ArrayList<>(), other = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName().toLowerCase(Locale.ROOT);
                if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("dummy") || n.startsWith("tun")) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String ip = a.getHostAddress();
                    if (n.startsWith("ap") || n.startsWith("swlan") || n.contains("softap") || n.startsWith("wlan1")) hot.add(ip);
                    else if (a.isSiteLocalAddress()) other.add(ip);
                }
            }
        } catch (Exception ignored) { }
        hot.addAll(other);
        return hot.isEmpty() ? "" : hot.get(0) + ":" + PixebService.PORT;
    }

    // ================================================================== outils d'affichage

    private ScrollView scroll(View v) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setVerticalScrollBarEnabled(false);
        s.addView(v);
        return s;
    }

    private LinearLayout vcol() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout hrow() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    /** Titre, dans la police de CarXride. */
    private TextView title(String s, int size) {
        TextView t = text(s, size, INK, false);
        t.setTypeface(titleFont);
        return t;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
