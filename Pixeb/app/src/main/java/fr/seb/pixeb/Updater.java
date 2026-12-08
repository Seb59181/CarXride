package fr.seb.pixeb;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
public class Updater {
private static final String API = "https://api.github.com/repos/Seb59181/CarXride/releases/latest";
private static final String ACTION = "fr.seb.pixeb.INSTALL_RESULT";
private final Activity act;
private final TextView info;
private final Button btn;
private String apkUrl;
private long current;
private String label = "";
/** Prévenu quand une mise à jour est trouvée (nom de la version), pour le bandeau de l'accueil. */
public interface Listener { void onUpdate(String version, String notes); }
private Listener listener;
public static Updater attach(Activity a, LinearLayout col, String versionLabel) {
return new Updater(a, col, versionLabel);
}
private String foundName, foundNotes = "";
public void setListener(Listener l) {
listener = l;
if (apkUrl != null && foundName != null) l.onUpdate(foundName, foundNotes);
}
/** Installe la mise à jour trouvée (bouton du bandeau de l'accueil). */
public void install() {
if (apkUrl != null) download(); else check();
}
/** Code interne correspondant à une étiquette de version « v1.05 » (v1.00 = 101, +1 par version). */
static long codeOf(String tag) {
java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\.(\\d{2})").matcher(tag);
if (!m.find()) return 0;
return 100 + (Long.parseLong(m.group(1)) - 1) * 100 + Long.parseLong(m.group(2)) + 1;
}
private Updater(Activity a, LinearLayout col, String versionLabel) {
label = versionLabel;
act = a;
try {
current = act.getPackageManager().getPackageInfo(act.getPackageName(), 0).getLongVersionCode();
} catch (Exception e) {
current = 0;
}
info = new TextView(a);
info.setTextColor(Color.parseColor("#9AA4AD"));
info.setTextSize(12);
info.setPadding(0, dp(8), 0, dp(8));
col.addView(info);
btn = new Button(a);
btn.setAllCaps(false);
btn.setTextColor(Color.WHITE);
GradientDrawable g = new GradientDrawable();
g.setColor(Color.parseColor("#0B0F17"));
g.setStroke(dp(1), Color.parseColor("#1E293B"));
g.setCornerRadius(dp(12));
btn.setBackground(g);
btn.setTextColor(Color.parseColor("#67E8F9"));
btn.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
btn.setOnClickListener(v -> {
if (apkUrl != null) download();
else check();
});
col.addView(btn);
IntentFilter f = new IntentFilter(ACTION);
if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
else a.registerReceiver(receiver, f);
info.setText("Version installée : " + label);
btn.setText("Rechercher une mise à jour");
check();
}
private void check() {
ui("Recherche de mise à jour…", false);
new Thread(() -> {
try {
HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
c.setRequestProperty("User-Agent", "CarXride");
c.setRequestProperty("Accept", "application/vnd.github+json");
c.setConnectTimeout(8000);
c.setReadTimeout(8000);
if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
JSONObject j = new JSONObject(read(c.getInputStream()));
String tag = j.getString("tag_name");
long latest = codeOf(tag);
final String latestName = tag.replaceAll("-.*", "");
final String notes = j.optString("body", "").trim().split("\n")[0];
String url = null;
JSONArray as = j.getJSONArray("assets");
for (int i = 0; i < as.length(); i++) {
JSONObject o = as.getJSONObject(i);
if (o.getString("name").endsWith(".apk")) url = o.getString("browser_download_url");
}
final String u = url;
if (latest > current && u != null) {
apkUrl = u;
ui("Mise à jour disponible : " + latestName + " (installée : " + label + ")", true, "Installer la mise à jour");
foundName = latestName;
foundNotes = notes;
final Listener l = listener;
if (l != null) act.runOnUiThread(() -> l.onUpdate(latestName, notes));
} else {
apkUrl = null;
ui("CarXride est à jour (" + label + ")", true, "Rechercher une mise à jour");
}
} catch (Exception e) {
apkUrl = null;
ui("Recherche impossible (" + e.getMessage() + ")", true, "Réessayer");
}
}).start();
}
private void download() {
ui("Téléchargement…", false);
new Thread(() -> {
try {
HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
c.setRequestProperty("User-Agent", "CarXride");
c.setConnectTimeout(10000);
c.setReadTimeout(20000);
c.setInstanceFollowRedirects(true);
if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
PackageInstaller pi = act.getPackageManager().getPackageInstaller();
PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
int id = pi.createSession(p);
try (PackageInstaller.Session s = pi.openSession(id)) {
try (InputStream in = c.getInputStream(); OutputStream out = s.openWrite("carxride.apk", 0, -1)) {
byte[] b = new byte[16384];
int n;
while ((n = in.read(b)) > 0) out.write(b, 0, n);
s.fsync(out);
}
Intent i = new Intent(ACTION).setPackage(act.getPackageName());
PendingIntent pend = PendingIntent.getBroadcast(act, id, i,
PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
s.commit(pend.getIntentSender());
}
ui("Installation… confirme sur l'écran Android", false);
} catch (Exception e) {
ui("Échec du téléchargement (" + e.getMessage() + ")", true, "Réessayer");
}
}).start();
}
private final BroadcastReceiver receiver = new BroadcastReceiver() {
@Override
public void onReceive(Context ctx, Intent i) {
int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
if (confirm != null) {
confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
act.startActivity(confirm);
}
} else if (st != PackageInstaller.STATUS_SUCCESS) {
String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
ui("Installation refusée : " + m, true, "Réessayer");
}
}
};
private void ui(String text, boolean enabled) {
ui(text, enabled, null);
}
private void ui(String text, boolean enabled, String label) {
act.runOnUiThread(() -> {
info.setText(text);
btn.setEnabled(enabled);
if (label != null) btn.setText(label);
});
}
private static String read(InputStream in) throws Exception {
java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
byte[] b = new byte[4096];
int n;
while ((n = in.read(b)) > 0) bo.write(b, 0, n);
return bo.toString("UTF-8");
}
private int dp(int v) {
return Math.round(v * act.getResources().getDisplayMetrics().density);
}
}
