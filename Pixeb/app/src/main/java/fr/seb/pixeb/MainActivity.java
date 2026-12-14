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
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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

    // Couleurs (reprises du visuel CarXride)
    private static final int BG = Color.parseColor("#0B0F17");
    private static final int CARD = Color.parseColor("#111623");
    private static final int FIELD = Color.parseColor("#0B0F17");
    private static final int BORDER = Color.parseColor("#1E293B");
    private static final int INK = Color.parseColor("#F1F5F9");
    private static final int MUTE = Color.parseColor("#94A3B8");
    private static final int DIM = Color.parseColor("#64748B");
    private static final int CYAN = Color.parseColor("#22D3EE");
    private static final int BLUE = Color.parseColor("#3B82F6");
    private static final int INDIGO = Color.parseColor("#6366F1");
    private static final int GREEN = Color.parseColor("#10B981");
    private static final int GREEN_T = Color.parseColor("#6EE7B7");
    private static final int RED = Color.parseColor("#F43F5E");
    private static final int RED_T = Color.parseColor("#FDA4AF");

    private static final String AA_PKG = "com.google.android.projection.gearhead";
    private static final String[] RES_KEYS = {"auto", "480", "720", "1080"};
    private static final String[] RES_LABELS = {"Auto", "Basse", "Moyenne", "Haute"};

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private final View[] tabs = new View[3];
    private final LinearLayout[] navItems = new LinearLayout[3];

    // En-tête
    private TextView pillDot, pillText;

    // Accueil
    private LinearLayout hotBox, aaBox, carCard, carPill;
    private TextView hotDot, hotSub, aaDot, aaSub;
    private View hotIcon, aaIcon;
    private TextView carAddr, carTitle, carSub, sessionTime, updText;
    private CarView carView;
    private LinearLayout updBanner;
    private Updater updater;

    // Notice
    private TextView noticeUrl, noticeOther;

    // Paramètres
    private final LinearLayout[] resBtns = new LinearLayout[4];
    private TextView battState, carName1, carName2, scaleTxt, sessSet, totalSet, codeTxt, histTxt;
    private final LinearLayout[] drvBtns = new LinearLayout[2];
    private final LinearLayout[] modeBtns = new LinearLayout[3];
    private final LinearLayout[] idleBtns = new LinearLayout[4];
    private static final String[] MODE_KEYS = {"auto", "wireless", "server"};
    private static final int[] IDLE_MIN = {0, 5, 10, 15};
    private TextView addrLabel, vpnState;
    private StatsView stats;
    private android.animation.ObjectAnimator blink;
    private LinearLayout perms;

    private boolean serverUp = false;

    // ================================================================== cycle de vie

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("pixeb", MODE_PRIVATE);
        if (!sp.getString("res", "720").matches("auto|480|720|1080")) sp.edit().putString("res", "720").apply();
        PixebService.loadSettings(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(Color.parseColor("#0D121D"));

        LinearLayout root = vcol();
        root.setBackgroundColor(BG);
        root.addView(header());
        View line = new View(this);
        line.setBackgroundColor(BORDER);
        root.addView(line, new LinearLayout.LayoutParams(-1, 1));

        FrameLayout content = new FrameLayout(this);
        tabs[0] = scroll(homeTab());
        tabs[1] = scroll(noticeTab());
        tabs[2] = scroll(settingsTab());
        for (View v : tabs) content.addView(v, new FrameLayout.LayoutParams(-1, -1));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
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
        h.removeCallbacksAndMessages(null);
    }

    private void tick() {
        refresh();
        h.postDelayed(this::tick, 1500);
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
        h.postDelayed(() -> moveTaskToBack(true), 1500);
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
        row.setPadding(dp(20), dp(14), dp(20), dp(14));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        logo.setBackground(round(CARD, 12, 0, 0));
        logo.setClipToOutline(true);
        row.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout titles = vcol();
        titles.setPadding(dp(12), 0, 0, 0);
        titles.addView(text("CarXride", 20, INK, true));
        titles.addView(text("Android Auto sans fil", 12, MUTE, false));
        row.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout pill = hrow();
        pill.setPadding(dp(10), dp(5), dp(12), dp(5));
        pill.setBackground(round(Color.parseColor("#1E293B"), 20, 1, Color.parseColor("#334155")));
        pillDot = text("●", 11, RED, false);
        pillText = text("Hors ligne", 12, Color.parseColor("#CBD5E1"), true);
        pillText.setPadding(dp(6), 0, 0, 0);
        pill.addView(pillDot);
        pill.addView(pillText);
        row.addView(pill);
        return row;
    }

    private View navBar() {
        LinearLayout nav = hrow();
        nav.setBackgroundColor(Color.parseColor("#0D121D"));
        nav.setPadding(dp(14), dp(8), dp(14), dp(10));
        String[] icons = {"⌂", "☰", "⚙"};
        String[] labels = {"Accueil", "Notice", "Paramètres"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            LinearLayout it = vcol();
            it.setGravity(Gravity.CENTER);
            it.setPadding(0, dp(6), 0, dp(6));
            TextView ic = text(icons[i], 20, MUTE, false);
            ic.setGravity(Gravity.CENTER);
            TextView lb = text(labels[i], 11, MUTE, true);
            lb.setGravity(Gravity.CENTER);
            it.addView(ic);
            it.addView(lb);
            it.setOnClickListener(v -> select(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.leftMargin = lp.rightMargin = dp(4);
            nav.addView(it, lp);
            navItems[i] = it;
        }
        return nav;
    }

    private void select(int k) {
        for (int i = 0; i < 3; i++) {
            boolean on = i == k;
            tabs[i].setVisibility(on ? View.VISIBLE : View.GONE);
            navItems[i].setBackground(on ? round(Color.parseColor("#263B82F6"), 16, 0, 0) : null);
            for (int c = 0; c < navItems[i].getChildCount(); c++)
                ((TextView) navItems[i].getChildAt(c)).setTextColor(on ? Color.parseColor("#67E8F9") : MUTE);
        }
        if (k == 2) updatePerms();
    }

    // ================================================================== onglet Accueil

    private View homeTab() {
        LinearLayout col = vcol();
        col.setPadding(dp(18), dp(16), dp(18), dp(16));

        // Bandeau « mise à jour disponible » (vérifiée au lancement)
        updBanner = hrow();
        updBanner.setPadding(dp(16), dp(10), dp(10), dp(10));
        updBanner.setBackground(round(Color.parseColor("#1A06B6D4"), 16, 1, Color.parseColor("#8006B6D4")));
        updText = text("", 13, INK, true);
        updText.setMaxLines(3);
        updBanner.addView(updText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView ub = text("Installer", 13, Color.WHITE, true);
        ub.setPadding(dp(16), dp(9), dp(16), dp(9));
        ub.setBackground(gradient(12));
        ub.setOnClickListener(v -> {
            if (updater != null) updater.install();
            if (blink != null) { blink.cancel(); blink = null; updBanner.setAlpha(1f); }
            updText.setText("Téléchargement…");
        });
        updBanner.addView(ub);
        updBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams ubp = new LinearLayout.LayoutParams(-1, -2);
        ubp.bottomMargin = dp(12);
        col.addView(updBanner, ubp);

        // Deux tuiles d'état : vert = actif, rouge = arrêté
        LinearLayout top = hrow();
        hotBox = vcol(); hotIcon = new TileIcon(this, 0); hotDot = new TextView(this); hotSub = new TextView(this);
        fillTile(hotBox, hotIcon, hotDot, "Partage de connexion", hotSub, Color.parseColor("#3B82F6"), Color.parseColor("#0E3A6B"));
        hotBox.setOnClickListener(v -> openTether());
        aaBox = vcol(); aaIcon = new TileIcon(this, 1); aaDot = new TextView(this); aaSub = new TextView(this);
        fillTile(aaBox, aaIcon, aaDot, "Android Auto", aaSub, Color.parseColor("#8B5CF6"), Color.parseColor("#3B1D7A"));
        aaBox.setOnClickListener(v -> openAndroidAuto());
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -2, 1);
        l1.rightMargin = dp(6);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1);
        l2.leftMargin = dp(6);
        top.addView(hotBox, l1);
        top.addView(aaBox, l2);
        col.addView(top);

        // Grande tuile : la voiture, l'adresse, le bouton et le temps de la session
        carCard = vcol();
        carCard.setGravity(Gravity.CENTER_HORIZONTAL);
        carCard.setPadding(dp(18), dp(20), dp(18), dp(18));
        carCard.setOnClickListener(v -> toggleService());

        carView = new CarView(this);
        carCard.addView(carView, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView al = addrLabel = text("ADRESSE DANS LE NAVIGATEUR", 10, DIM, true);
        al.setGravity(Gravity.CENTER);
        al.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = dp(14);
        carCard.addView(al, alp);
        carAddr = text("", 19, Color.parseColor("#67E8F9"), true);
        carAddr.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        carAddr.setMaxLines(2);
        carAddr.setAutoSizeTextTypeUniformWithConfiguration(9, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        carAddr.setGravity(Gravity.CENTER);
        carAddr.setPadding(0, dp(4), 0, dp(16));
        carCard.addView(carAddr, new LinearLayout.LayoutParams(-1, -2));

        carPill = hrow();
        carPill.setGravity(Gravity.CENTER);
        carTitle = text("", 17, INK, true);
        carTitle.setGravity(Gravity.CENTER);
        carPill.addView(carTitle);
        carCard.addView(carPill, new LinearLayout.LayoutParams(-1, dp(64)));
        carSub = text("", 12, MUTE, false);
        carSub.setGravity(Gravity.CENTER);
        carSub.setPadding(0, dp(10), 0, 0);
        carCard.addView(carSub, new LinearLayout.LayoutParams(-1, -2));

        sessionTime = text("", 13, Color.parseColor("#CBD5E1"), true);
        sessionTime.setGravity(Gravity.CENTER);
        sessionTime.setPadding(dp(14), dp(7), dp(14), dp(7));
        sessionTime.setBackground(round(FIELD, 20, 1, BORDER));
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(-2, -2);
        stp.topMargin = dp(12);
        carCard.addView(sessionTime, stp);

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, 0, 1);
        cp.topMargin = dp(12);
        col.addView(carCard, cp);
        return col;
    }

    /** Tuile du haut : grande icône blanche, titre, état et bouton flèche rond, sur un fond dégradé. */
    private void fillTile(LinearLayout box, View icon, TextView dot, String title, TextView sub, int accent, int deep) {
        box.setPadding(dp(16), dp(16), dp(14), dp(14));
        box.setTag(new int[]{accent, deep});
        box.addView(icon, new LinearLayout.LayoutParams(dp(54), dp(54)));
        TextView t = text(title, 16, Color.WHITE, true);
        t.setPadding(0, dp(14), 0, 0);
        box.addView(t);
        LinearLayout r = hrow();
        dot.setText("●");
        dot.setTextSize(11);
        dot.setPadding(0, 0, dp(6), 0);
        r.addView(dot);
        sub.setTextSize(12);
        sub.setMaxLines(2);
        r.addView(sub, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = text("›", 24, Color.WHITE, true);
        arrow.setGravity(Gravity.CENTER);
        arrow.setIncludeFontPadding(false);
        arrow.setBackground(round(accent, 17, 0, 0));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(34), dp(34));
        ap.leftMargin = dp(6);
        r.addView(arrow, ap);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(4);
        box.addView(r, rp);
    }

    /** Vert = actif, rouge = arrêté (contour et état) ; le fond reste aux couleurs de la tuile. */
    private void paintTile(LinearLayout box, View icon, TextView dot, TextView sub, boolean on, String onText, String offText) {
        int[] col = (int[]) box.getTag();
        int c = on ? GREEN : RED;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{alpha(col[1], 0xFF), Color.parseColor("#0B1020")});
        g.setCornerRadius(dp(24));
        g.setStroke(dp(2), alpha(c, 0x99));
        box.setBackground(g);
        dot.setTextColor(c);
        sub.setText(on ? onText : offText);
        sub.setTextColor(on ? GREEN_T : RED_T);
    }

    // ================================================================== onglet Notice

    private View noticeTab() {
        LinearLayout col = vcol();
        col.setPadding(dp(18), dp(18), dp(18), dp(24));

        LinearLayout intro = vcol();
        intro.setPadding(dp(16), dp(16), dp(16), dp(16));
        intro.setBackground(round(Color.parseColor("#131B2E"), 22, 1, Color.parseColor("#403B82F6")));
        intro.addView(text("Guide de mise en marche", 17, Color.WHITE, true));
        TextView it = text("Android Auto sur l'écran de ta voiture, en quelques étapes.", 12, MUTE, false);
        it.setPadding(0, dp(4), 0, 0);
        intro.addView(it);
        col.addView(intro);

        step(col, 1, "Android Auto : rien à faire en général",
                "CarXride démarre Android Auto en mode sans fil, comme une voiture compatible. "
                        + "La première fois, accepte la demande d'Android Auto sur le téléphone.");
        step(col, 2, "En secours : le serveur de l'unité principale",
                "Si le mode sans fil ne marche pas sur ton téléphone : dans les réglages d'Android Auto, touche 10 fois « Version » "
                        + "(mode développeur), puis menu ⋮ → « Démarrer le serveur de l'unité principale ». "
                        + "À refaire après chaque redémarrage du téléphone.");
        step(col, 3, "Activer le partage de connexion",
                "Allume le point d'accès Wi-Fi du téléphone : le bouton de l'accueil passe au vert. "
                        + "Si CarXride est lancé et que le partage est éteint, une notification te le propose.");
        step(col, 4, "Connecter la voiture au Wi-Fi du téléphone",
                "Sur l'écran de la voiture, connecte-toi au réseau Wi-Fi du téléphone. Elle s'y reconnectera ensuite toute seule.\n"
                        + "Important : dans les réglages Wi-Fi de la voiture, choisis ce réseau et coche l'option pour rester "
                        + "connecté en roulant (D). Sinon, le Wi-Fi se coupe dès que tu passes en D.\n"
                        + "Coupe AdGuard (ou tout autre VPN) pendant le trajet : CarXride utilise un VPN local pour que la voiture "
                        + "joigne le téléphone, et Android n'en accepte qu'un à la fois.");
        LinearLayout s5 = step(col, 5, "Lancer CarXride et ouvrir le navigateur de la voiture",
                "Touche la grande tuile de l'accueil (ou laisse le Bluetooth la lancer tout seul), puis ouvre cette adresse "
                        + "dans le navigateur de la voiture et mets-la en favori (celle-ci, pas l'adresse en 10-… qui s'affiche ensuite). La première fois, touche « Continuer » sur le téléphone.");
        LinearLayout box = hrow();
        box.setPadding(dp(12), dp(8), dp(8), dp(8));
        box.setBackground(round(FIELD, 12, 1, BORDER));
        noticeUrl = text("", 13, Color.parseColor("#67E8F9"), true);
        noticeUrl.setTypeface(Typeface.MONOSPACE);
        box.addView(noticeUrl, new LinearLayout.LayoutParams(0, -2, 1));
        TextView copy = text("Copier", 12, Color.parseColor("#93C5FD"), true);
        copy.setPadding(dp(10), dp(6), dp(10), dp(6));
        copy.setBackground(round(Color.parseColor("#333B82F6"), 10, 0, 0));
        copy.setOnClickListener(v -> copy(noticeUrl.getText().toString()));
        box.addView(copy);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(10);
        s5.addView(box, bp);
        noticeOther = text("", 11, DIM, false);
        noticeOther.setPadding(0, dp(6), 0, 0);
        s5.addView(noticeOther);

        LinearLayout tip = vcol();
        tip.setPadding(dp(16), dp(14), dp(16), dp(14));
        tip.setBackground(round(CARD, 20, 1, BORDER));
        tip.addView(text("Bon à savoir", 14, Color.WHITE, true));
        TextView tt = text("• Le son passe par le Bluetooth de la voiture. Dans Waze, active « Volume Media ».\n"
                + "• Pour Gemini et l'Assistant, autorise le micro et « Affichage par-dessus les apps » (Paramètres).\n"
                + "• Si l'image ne s'affiche pas, ouvre le Log (Paramètres) et envoie-le.", 12, MUTE, false);
        tt.setLineSpacing(0, 1.3f);
        tt.setPadding(0, dp(6), 0, 0);
        tip.addView(tt);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(12);
        col.addView(tip, tp);

        TextView back = text("Retourner à l'écran de connexion  ›", 14, Color.WHITE, true);
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, dp(15), 0, dp(15));
        back.setBackground(gradient(16));
        back.setOnClickListener(v -> select(0));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(-1, -2);
        kp.topMargin = dp(16);
        col.addView(back, kp);
        return col;
    }

    private LinearLayout step(LinearLayout col, int n, String title, String body) {
        LinearLayout row = hrow();
        row.setGravity(Gravity.TOP);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(round(CARD, 20, 1, BORDER));
        TextView num = text(String.valueOf(n), 12, Color.WHITE, true);
        num.setGravity(Gravity.CENTER);
        num.setBackground(gradient(10));
        row.addView(num, new LinearLayout.LayoutParams(dp(28), dp(28)));
        LinearLayout c = vcol();
        c.setPadding(dp(14), 0, 0, 0);
        c.addView(text(title, 14, Color.WHITE, true));
        TextView b = text(body, 12, MUTE, false);
        b.setLineSpacing(0, 1.3f);
        b.setPadding(0, dp(4), 0, 0);
        c.addView(b);
        row.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        col.addView(row, lp);
        return c;
    }

    // ================================================================== onglet Paramètres

    private View settingsTab() {
        LinearLayout col = vcol();
        col.setPadding(dp(18), dp(18), dp(18), dp(24));

        // 0. Version (en haut)
        LinearLayout ver = card(col);
        String vn = "1.00";
        try { vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        LinearLayout vr = hrow();
        vr.addView(text("CarXride", 17, Color.WHITE, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView vt = text("v" + vn, 14, CYAN, true);
        vt.setPadding(dp(10), dp(3), dp(10), dp(3));
        vt.setBackground(round(Color.parseColor("#1A06B6D4"), 8, 1, Color.parseColor("#3306B6D4")));
        vr.addView(vt);
        ver.addView(vr);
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

        TextView test = text("✓  Tester ma configuration", 14, Color.WHITE, true);
        test.setGravity(Gravity.CENTER);
        test.setPadding(0, dp(14), 0, dp(14));
        test.setBackground(gradient(16));
        test.setOnClickListener(v -> checkSetup());
        LinearLayout.LayoutParams tsp = new LinearLayout.LayoutParams(-1, -2);
        tsp.topMargin = dp(14);
        col.addView(test, tsp);

        // 0b. Connexion à Android Auto
        LinearLayout cx = card(col);
        cx.addView(section("Connexion à Android Auto"));
        LinearLayout cseg = hrow();
        String[][] ml = {{"✦", "Auto"}, {"📶", "Sans fil"}, {"⚙", "Serveur"}};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            LinearLayout o = option(ml[i][0], ml[i][1], null, v -> setMode(MODE_KEYS[k]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(8);
            cseg.addView(o, lp);
            modeBtns[i] = o;
        }
        LinearLayout.LayoutParams csp = new LinearLayout.LayoutParams(-1, -2);
        csp.topMargin = dp(10);
        cx.addView(cseg, csp);
        TextView ch = text("Auto : sans fil d'abord (pas de mode développeur), puis le serveur de l'unité principale en secours.", 11, DIM, false);
        ch.setPadding(0, dp(8), 0, 0);
        cx.addView(ch);
        paintMode();

        // 1. Résolution vidéo
        LinearLayout res = card(col);
        res.addView(section("Résolution vidéo"));
        LinearLayout seg = hrow();
        String[] bars = {"⟳", "▂", "▂▄", "▂▄▆"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            LinearLayout o = option(bars[i], RES_LABELS[i], null, v -> setRes(RES_KEYS[k]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(6);
            seg.addView(o, lp);
            resBtns[i] = o;
        }
        LinearLayout.LayoutParams sgp = new LinearLayout.LayoutParams(-1, -2);
        sgp.topMargin = dp(10);
        res.addView(seg, sgp);
        TextView rh = text("Auto : démarre en Moyenne et baisse tout seul si le Wi-Fi ne suit pas. Haute : plus net, demande un bon Wi-Fi.", 11, DIM, false);
        rh.setPadding(0, dp(8), 0, 0);
        res.addView(rh);

        // 1b. Taille de l'interface
        LinearLayout sz = card(col);
        sz.addView(section("Taille de l'interface"));
        LinearLayout step = hrow();
        step.setGravity(Gravity.CENTER);
        step.setPadding(dp(6), dp(6), dp(6), dp(6));
        step.setBackground(round(FIELD, 30, 1, BORDER));
        scaleTxt = text(AaLink.scale + " %", 22, Color.WHITE, true);
        scaleTxt.setGravity(Gravity.CENTER);
        step.addView(roundBtn("−", v -> stepScale(-10)));
        step.addView(scaleTxt, new LinearLayout.LayoutParams(dp(120), -2));
        step.addView(roundBtn("+", v -> stepScale(10)));
        LinearLayout.LayoutParams stl = new LinearLayout.LayoutParams(-2, -2);
        stl.gravity = Gravity.CENTER_HORIZONTAL;
        stl.topMargin = dp(12);
        sz.addView(step, stl);
        TextView sh = text("Taille des éléments d'Android Auto • conseillé : 120 %", 11, DIM, false);
        sh.setGravity(Gravity.CENTER);
        sh.setPadding(0, dp(10), 0, 0);
        sz.addView(sh, new LinearLayout.LayoutParams(-1, -2));

        // 1c. Position du volant
        LinearLayout dv = card(col);
        dv.addView(section("Position du volant"));
        LinearLayout dseg = hrow();
        String[][] dl = {{"◧", "Gauche", null}, {"◨", "Droite", null}};
        for (int i = 0; i < 2; i++) {
            final int k = i;
            LinearLayout o = option(dl[i][0], dl[i][1], dl[i][2], v -> setDriver(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(8);
            dseg.addView(o, lp);
            drvBtns[i] = o;
        }
        LinearLayout.LayoutParams dsp = new LinearLayout.LayoutParams(-1, -2);
        dsp.topMargin = dp(10);
        dv.addView(dseg, dsp);

        // 1d. Options d'affichage
        LinearLayout op = card(col);
        op.addView(section("Options"));
        LinearLayout o1 = vcol();
        o1.setPadding(0, dp(10), 0, dp(10));
        op.addView(o1);
        switchRow(o1, "Indicateur de qualité",
                "Affiche dans la voiture les images par seconde et le retard, avec une pastille verte, orange ou rouge", "quality", false);
        View osep = new View(this);
        osep.setBackgroundColor(BORDER);
        op.addView(osep, new LinearLayout.LayoutParams(-1, 1));
        LinearLayout o2 = vcol();
        o2.setPadding(0, dp(10), 0, 0);
        op.addView(o2);
        switchRow(o2, "Retour haptique",
                "Petite vibration quand la voiture se connecte ou se déconnecte", "haptic");
        View osep2 = new View(this);
        osep2.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams os2 = new LinearLayout.LayoutParams(-1, 1);
        os2.topMargin = dp(10);
        op.addView(osep2, os2);
        LinearLayout o3 = vcol();
        o3.setPadding(0, dp(10), 0, 0);
        op.addView(o3);
        switchRow(o3, "Son dans la voiture",
                "Les sons d'Android Auto passent par les haut-parleurs de la voiture (navigateur), après un premier toucher sur l'écran", "audio_car");

        // 2. Optimisation batterie
        LinearLayout bat = card(col);
        LinearLayout br = hrow();
        LinearLayout bl = vcol();
        bl.addView(text("Optimisation batterie", 14, Color.WHITE, true));
        battState = text("", 11, MUTE, false);
        bl.addView(battState);
        br.addView(bl, new LinearLayout.LayoutParams(0, -2, 1));
        br.addView(smallAction("Régler", v -> askBattery()));
        bat.addView(br);

        // 3. Démarrage à la connexion Bluetooth
        LinearLayout st = card(col);
        switchRow(st, "Démarrage à la connexion Bluetooth",
                "Lancer CarXride quand le téléphone se connecte à la voiture", "auto_start");
        carName1 = text("", 12, Color.parseColor("#CBD5E1"), false);
        carName1.setPadding(dp(12), dp(10), dp(12), dp(10));
        carName1.setBackground(round(FIELD, 12, 1, BORDER));
        carName1.setOnClickListener(v -> chooseCar());
        LinearLayout.LayoutParams cnp = new LinearLayout.LayoutParams(-1, -2);
        cnp.topMargin = dp(10);
        st.addView(carName1, cnp);

        // 4. Arrêt à la déconnexion Bluetooth (même véhicule)
        LinearLayout sto = card(col);
        switchRow(sto, "Arrêt à la déconnexion Bluetooth",
                "Désactivé : CarXride reste actif quand le Bluetooth coupe", "auto_stop");
        carName2 = text("", 11, MUTE, false);
        carName2.setPadding(0, dp(8), 0, dp(10));
        sto.addView(carName2);
        View sl = new View(this);
        sl.setBackgroundColor(BORDER);
        sto.addView(sl, new LinearLayout.LayoutParams(-1, 1));
        LinearLayout both = vcol();
        both.setPadding(0, dp(10), 0, 0);
        sto.addView(both);
        switchRow(both, "Bluetooth et Wi-Fi perdus",
                "N'arrêter que si le Bluetooth ET le Wi-Fi de la voiture sont perdus (évite les micro-coupures)", "stop_both");
        updateCarNames();

        // 4a. Arrêt sans page de la voiture
        LinearLayout ic = card(col);
        ic.addView(section("Arrêt si la voiture n'affiche rien"));
        LinearLayout iseg = hrow();
        String[] il = {"Jamais", "5 min", "10 min", "15 min"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            LinearLayout o = option("", il[i], null, v -> setIdle(IDLE_MIN[k]));
            o.getChildAt(0).setVisibility(View.GONE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = dp(6);
            iseg.addView(o, lp);
            idleBtns[i] = o;
        }
        LinearLayout.LayoutParams isp = new LinearLayout.LayoutParams(-1, -2);
        isp.topMargin = dp(10);
        ic.addView(iseg, isp);
        TextView ih = text("CarXride s'arrête si la page n'est pas ouverte dans la voiture pendant ce temps.", 11, DIM, false);
        ih.setPadding(0, dp(8), 0, 0);
        ic.addView(ih);
        paintIdle();

        // 4b. VPN
        LinearLayout vp = card(col);
        LinearLayout vt2 = hrow();
        vt2.addView(section("Accès de la voiture (VPN)"));
        vp.addView(vt2);
        vpnState = text("", 12, MUTE, false);
        vpnState.setPadding(0, dp(6), 0, 0);
        vp.addView(vpnState);
        LinearLayout vin = vcol();
        vin.setPadding(0, dp(10), 0, 0);
        vp.addView(vin);
        TextView vex = text("La Tesla refuse les adresses privées du partage de connexion. Comme TaaDa, CarXride donne au "
                + "téléphone une adresse publique fixe (" + PixebVpn.VIP + ") par un VPN local : rien ne sort sur internet. "
                + "Un seul VPN à la fois : coupe AdGuard pendant le trajet.", 11, DIM, false);
        vex.setPadding(0, dp(6), 0, 0);
        vin.addView(vex);
        switchRow(vin, "Adresse fixe pour la voiture", "VPN local démarré avec CarXride", "vpn", true);
        final TextView vm = smallAction("Variante : " + PixebVpn.modeLabel(PixebVpn.mode(this)), null);
        vm.setOnClickListener(v -> {
            final String[] keys = {"taada", "bypass", "minimal"};
            String[] labels = {"Comme TaaDa (recommandé)", "Contournable", "Minimal (seule l'adresse fixe)"};
            int cur = java.util.Arrays.asList(keys).indexOf(PixebVpn.mode(this));
            new AlertDialog.Builder(this).setTitle("Variante du VPN")
                    .setSingleChoiceItems(labels, Math.max(0, cur), (d, w) -> {
                        sp.edit().putString("vpn_mode", keys[w]).apply();
                        vm.setText("Variante : " + PixebVpn.modeLabel(keys[w]));
                        d.dismiss();
                        if (PixebService.running && sp.getBoolean("vpn", true)) {
                            PixebVpn.stop(this);
                            h.postDelayed(() -> PixebVpn.start(this), 800);
                        }
                    }).show();
        });
        LinearLayout.LayoutParams vmp = new LinearLayout.LayoutParams(-2, -2);
        vmp.topMargin = dp(8);
        vin.addView(vm, vmp);

        // 4c. Temps de connexion
        LinearLayout tc = card(col);
        tc.addView(section("Temps de connexion"));
        sessSet = text("", 13, INK, false);
        sessSet.setPadding(0, dp(10), 0, 0);
        tc.addView(sessSet);
        totalSet = text("", 13, INK, false);
        totalSet.setPadding(0, dp(6), 0, dp(10));
        tc.addView(totalSet);
        // Le temps total ne se remet plus à zéro : il est affiché à la voiture à chaque connexion

        codeTxt = text("", 13, INK, false); // code d'accès retiré : le mot de passe du partage de connexion suffit

        // 4e. Historique des trajets
        LinearLayout hi = card(col);
        hi.addView(section("Historique des trajets"));
        histTxt = text("", 13, INK, false);
        histTxt.setLineSpacing(0, 1.35f);
        histTxt.setPadding(0, dp(10), 0, 0);
        stats = new StatsView(this);
        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(-1, dp(120));
        svp.topMargin = dp(12);
        hi.addView(stats, svp);
        hi.addView(histTxt);

        // 4f. Sauvegarde des réglages
        LinearLayout bk = card(col);
        bk.addView(section("Sauvegarde des réglages"));
        TextView bt = text("Pour retrouver tes réglages après un changement de téléphone.", 12, MUTE, false);
        bt.setPadding(0, dp(6), 0, dp(10));
        bk.addView(bt);
        LinearLayout br2 = hrow();
        br2.addView(smallAction("Exporter", v -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "CarXride-reglages.json"), 20)));
        TextView imp = smallAction("Importer", v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 21));
        LinearLayout.LayoutParams ipp = new LinearLayout.LayoutParams(-2, -2);
        ipp.leftMargin = dp(10);
        br2.addView(imp, ipp);
        bk.addView(br2);

        // 5. Autorisations
        LinearLayout pc = card(col);
        pc.addView(section("Autorisations"));
        perms = vcol();
        pc.addView(perms);

        // 6. Log
        TextView log = text("Journal de diagnostic (Log)", 14, Color.parseColor("#E2E8F0"), true);
        log.setGravity(Gravity.CENTER);
        log.setPadding(0, dp(15), 0, dp(15));
        log.setBackground(round(CARD, 16, 1, BORDER));
        log.setOnClickListener(v -> showLog());
        LinearLayout.LayoutParams lgp = new LinearLayout.LayoutParams(-1, -2);
        lgp.topMargin = dp(14);
        col.addView(log, lgp);

        // 7. Diagnostic complet : autotest du chemin suivi par la voiture
        TextView dg = text("Diagnostic complet (autotest)", 14, Color.parseColor("#E2E8F0"), true);
        dg.setGravity(Gravity.CENTER);
        dg.setPadding(0, dp(15), 0, dp(15));
        dg.setBackground(round(CARD, 16, 1, BORDER));
        dg.setOnClickListener(v -> showDiag());
        LinearLayout.LayoutParams dgp = new LinearLayout.LayoutParams(-1, -2);
        dgp.topMargin = dp(10);
        col.addView(dg, dgp);
        return col;
    }

    private LinearLayout card(LinearLayout col) {
        LinearLayout c = vcol();
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        c.setBackground(round(CARD, 22, 1, BORDER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (col.getChildCount() > 0) lp.topMargin = dp(14);
        col.addView(c, lp);
        return c;
    }

    private TextView section(String s) {
        return text(s.toUpperCase(Locale.FRANCE), 12, CYAN, true);
    }

    private void switchRow(LinearLayout parent, String title, String sub, String key) {
        switchRow(parent, title, sub, key, true);
    }

    private void switchRow(LinearLayout parent, String title, String sub, String key, boolean def) {
        LinearLayout r = hrow();
        LinearLayout l = vcol();
        l.addView(text(title, 14, Color.WHITE, true));
        l.addView(text(sub, 11, MUTE, false));
        r.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(sp.getBoolean(key, def));
        sw.setOnCheckedChangeListener((b, on) -> {
            sp.edit().putBoolean(key, on).apply();
            toast(title + (on ? " : activé" : " : désactivé"));
            if (key.equals("vpn") && PixebService.running) {
                if (on) PixebVpn.start(this); else PixebVpn.stop(this);
            }
        });
        r.addView(sw);
        parent.addView(r);
    }

    private TextView smallAction(String label, View.OnClickListener l) {
        TextView b = text(label, 12, Color.parseColor("#67E8F9"), true);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setBackground(round(FIELD, 12, 1, BORDER));
        b.setOnClickListener(l);
        return b;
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

    /** Carte de choix : icône, titre, précision. */
    private LinearLayout option(String icon, String label, String sub, View.OnClickListener l) {
        LinearLayout o = vcol();
        o.setGravity(Gravity.CENTER);
        o.setPadding(dp(6), dp(12), dp(6), dp(12));
        TextView i = text(icon, 18, MUTE, true);
        i.setGravity(Gravity.CENTER);
        TextView t = text(label, 14, MUTE, true);
        t.setGravity(Gravity.CENTER);
        o.addView(i);
        o.addView(t);
        if (sub != null) {
            TextView u = text(sub, 11, DIM, false);
            u.setGravity(Gravity.CENTER);
            o.addView(u);
        }
        o.setOnClickListener(l);
        return o;
    }

    private void paintOption(LinearLayout o, boolean on) {
        o.setBackground(on ? round(Color.parseColor("#1F06B6D4"), 16, 2, CYAN) : round(FIELD, 16, 1, BORDER));
        ((TextView) o.getChildAt(0)).setTextColor(on ? CYAN : DIM);
        ((TextView) o.getChildAt(1)).setTextColor(on ? Color.WHITE : MUTE);
        if (o.getChildCount() > 2) ((TextView) o.getChildAt(2)).setTextColor(on ? Color.parseColor("#67E8F9") : DIM);
    }

    private final Runnable scaleApply = () -> applyScale(Integer.parseInt(scaleTxt.getText().toString().replace(" %", "")));

    /** −/+ : la reconnexion n'a lieu qu'une fois les appuis terminés. */
    private void stepScale(int d) {
        int cur = Integer.parseInt(scaleTxt.getText().toString().replace(" %", ""));
        int n = Math.max(80, Math.min(160, cur + d));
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

    private TextView roundBtn(String label, View.OnClickListener l) {
        TextView b = text(label, 20, CYAN, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(FIELD, 22, 1, Color.parseColor("#6606B6D4")));
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return b;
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
        carName1.setText("🚗  " + (n.isEmpty() ? "Choisir le véhicule Bluetooth" : n + "  — changer"));
        carName2.setText("Véhicule : " + (n.isEmpty() ? "non choisi (à choisir au-dessus)" : n));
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

    private void permRow(String label, Boolean ok, View.OnClickListener l) {
        if (perms.getChildCount() > 0) {
            View sep = new View(this);
            sep.setBackgroundColor(BORDER);
            perms.addView(sep, new LinearLayout.LayoutParams(-1, 1));
        }
        LinearLayout r = hrow();
        r.setPadding(0, dp(12), 0, dp(12));
        r.addView(text(label, 14, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(text(ok == null ? "↗" : (ok ? "✅" : "⚠️"), 16, ok == null ? CYAN : INK, false));
        r.setOnClickListener(l);
        perms.addView(r);
    }

    /** Liste des autorisations (✅ accordée, ⚠️ à accorder : un appui ouvre la demande). */
    private void updatePerms() {
        if (battState != null) battState.setText(batteryFree()
                ? "CarXride n'est pas restreint ✓" : "Restreint : CarXride peut être coupé en route");
        updateHistory();
        if (perms == null) return;
        perms.removeAllViews();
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
        startForegroundService(new Intent(this, PixebService.class));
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

        // Serveur Android Auto : pas de vérification en arrière-plan (elle bloquait Android Auto).
        // L'état vient de la vraie liaison quand CarXride tourne ; sinon on garde le dernier état connu.
        serverUp = run ? (AaLink.serverUp || aa) : AaLink.serverUp;

        paintTile(hotBox, hotIcon, hotDot, hotSub, hot, "Actif", "Coupé");
        boolean stuck = run && AaLink.stuck();
        paintTile(aaBox, aaIcon, aaDot, aaSub, serverUp && !stuck,
                run ? (AaLink.transport.isEmpty() ? "Connecté" : "Connecté (" + AaLink.transport + ")") : "Prêt (dernier état)",
                stuck ? "Bloqué : touche pour relancer" : run ? "En attente" : "Vérifié au démarrage");

        // Nom fixe dès que l'option est active (le VPN démarre avec CarXride)
        carAddr.setText(PixebService.webUrl(this).substring(8));
        boolean other = PixebVpn.otherVpn(this);
        addrLabel.setText("ADRESSE DANS LE NAVIGATEUR");
        addrLabel.setTextColor(DIM);
        vpnState.setText(PixebVpn.up ? "● " + PixebVpn.state
                : other ? "● Un autre VPN est actif (AdGuard…) : coupe-le, la voiture ne pourra pas joindre le téléphone."
                : run ? "● " + PixebVpn.state : "● Inactif (démarre avec CarXride)");
        vpnState.setTextColor(PixebVpn.up ? GREEN_T : other ? Color.parseColor("#FBBF24") : MUTE);

        carView.setState(run && aa ? (PixebService.clients > 0 ? 3 : 2) : (run || (hot && serverUp)) ? 1 : 0);

        int pillColor;
        String pillLabel;
        if (!run) {
            boolean ready = hot;
            carCard.setBackground(round(CARD, 26, 1, ready ? Color.parseColor("#7306B6D4") : BORDER));
            carPill.setBackground(ready ? gradient(18) : round(Color.parseColor("#1E293B"), 18, 1, Color.parseColor("#334155")));
            carTitle.setText(ready ? "▶  Connecter" : "Hors connexion");
            carTitle.setTextColor(ready ? Color.WHITE : Color.parseColor("#CBD5E1"));
            carSub.setText(ready ? "Appuie ici pour démarrer CarXride"
                    : "Active le partage de connexion (tuile de gauche)");
            pillColor = ready ? CYAN : RED;
            pillLabel = ready ? "Prêt" : "Hors ligne";
        } else if (!aa) {
            carCard.setBackground(round(CARD, 26, 1, Color.parseColor("#993B82F6")));
            carPill.setBackground(round(Color.parseColor("#403B82F6"), 18, 1, Color.parseColor("#663B82F6")));
            carTitle.setText("Connexion…");
            carTitle.setTextColor(Color.parseColor("#A5F3FC"));
            carSub.setText(stuck ? AaLink.STUCK : PixebService.aaStatus.isEmpty() ? "Appuie pour arrêter" : PixebService.aaStatus);
            pillColor = Color.parseColor("#FBBF24");
            pillLabel = "Connexion";
        } else {
            carCard.setBackground(round(CARD, 26, 2, BLUE));
            carPill.setBackground(round(Color.parseColor("#3310B981"), 18, 1, Color.parseColor("#8010B981")));
            carTitle.setText("■  Connecté");
            carTitle.setTextColor(GREEN_T);
            carSub.setText(PixebService.clients > 0 ? "Android Auto est affiché • appuie pour arrêter"
                    : "Ouvre l'adresse ci-dessus dans le navigateur de la voiture");
            pillColor = GREEN;
            pillLabel = "Connecté";
        }
        pillDot.setTextColor(pillColor);
        pillText.setText(pillLabel);

        long total = run ? PixebService.totalMs : sp.getLong("total_ms", PixebService.totalMs);
        sessionTime.setText("⏱  Session : " + dur(PixebService.sessionMs));
        sessSet.setText("Session en cours : " + dur(PixebService.sessionMs));
        totalSet.setText("Depuis la première utilisation : " + dur(total));
        String code = PixebService.accessCode(this);
        codeTxt.setText(code.isEmpty() ? "Désactivé : tout appareil du partage de connexion peut ouvrir la page."
                : "Code actuel : " + code + "\nAdresse : " + PixebService.webUrl(this));

        noticeUrl.setText(PixebService.webUrl(this));
        String ip = firstIp();
        noticeOther.setText(ip.isEmpty() ? "" : "Sur un ordinateur du partage : " + PixebService.fullUrl(this, ip));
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
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int color, int radius, int stroke, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (stroke > 0) g.setStroke(Math.max(1, dp(stroke) / 2 + 1), strokeColor);
        return g;
    }

    /** Dégradé de l'icône : cyan → bleu → indigo. */
    private GradientDrawable gradient(int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#06B6D4"), BLUE, INDIGO});
        g.setCornerRadius(dp(radius));
        return g;
    }

    private static int alpha(int c, int a) {
        return (c & 0x00FFFFFF) | (a << 24);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
