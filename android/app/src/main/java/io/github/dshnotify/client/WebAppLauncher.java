package io.github.dshnotify.client;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Browser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Resolves installed home-screen web apps (e.g. WebAPKs) before falling back to a browser. */
public final class WebAppLauncher {
  private static final String BROWSER_PROBE_URL = "https://browser-probe.example/";

  public static final class Target {
    public final String packageName;
    public final String activityName;
    public final String label;
    public final boolean webApp;
    public final boolean webApk;

    Target(String packageName, String activityName, String label, boolean webApp, boolean webApk) {
      this.packageName = packageName;
      this.activityName = activityName;
      this.label = label;
      this.webApp = webApp;
      this.webApk = webApk;
    }
  }

  private WebAppLauncher() {}

  static boolean isWebApkPackage(String packageName) {
    return packageName != null
      && (packageName.startsWith("org.chromium.webapk.") || packageName.contains(".webapk."));
  }

  private static Intent viewIntent(String url) {
    return new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
  }

  private static boolean isUsable(PackageManager pm, String selfPackage, ResolveInfo info) {
    if (info == null || info.activityInfo == null) return false;
    ActivityInfo ai = info.activityInfo;
    if (ai.packageName == null || ai.name == null || ai.packageName.equals(selfPackage)) return false;
    if (!ai.exported) return false;
    int state = pm.getComponentEnabledSetting(new ComponentName(ai.packageName, ai.name));
    if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
      || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
      || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
      return false;
    }
    return state != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || ai.enabled;
  }

  private static Set<String> genericBrowserPackages(PackageManager pm) {
    Set<String> browsers = new HashSet<>();
    List<ResolveInfo> probed = pm.queryIntentActivities(viewIntent(BROWSER_PROBE_URL), PackageManager.MATCH_ALL);
    if (probed == null) return browsers;
    for (ResolveInfo info : probed) {
      if (info != null && info.activityInfo != null && info.activityInfo.packageName != null) {
        browsers.add(info.activityInfo.packageName);
      }
    }
    return browsers;
  }

  public static List<Target> resolveTargets(Context context, String url) {
    Uri uri = url == null ? null : Uri.parse(url);
    if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
      return Collections.emptyList();
    }
    PackageManager pm = context.getPackageManager();
    String self = context.getPackageName();
    Set<String> browsers = genericBrowserPackages(pm);
    List<ResolveInfo> matches = pm.queryIntentActivities(
      viewIntent(url),
      PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_ALL
    );
    if (matches == null || matches.isEmpty()) return Collections.emptyList();

    Map<String, Target> byPackage = new HashMap<>();
    for (ResolveInfo info : matches) {
      if (!isUsable(pm, self, info)) continue;
      String pkg = info.activityInfo.packageName;
      if (byPackage.containsKey(pkg)) continue;
      CharSequence rawLabel = info.loadLabel(pm);
      String label = rawLabel == null ? "" : rawLabel.toString().trim();
      if (label.isEmpty()) label = pkg;
      boolean webApp = !browsers.contains(pkg);
      boolean webApk = webApp && isWebApkPackage(pkg);
      byPackage.put(pkg, new Target(pkg, info.activityInfo.name, label, webApp, webApk));
    }

    List<Target> out = new ArrayList<>(byPackage.values());
    Collections.sort(out, new Comparator<Target>() {
      @Override public int compare(Target a, Target b) {
        int c = Boolean.compare(b.webApk, a.webApk);
        if (c != 0) return c;
        c = Boolean.compare(b.webApp, a.webApp);
        if (c != 0) return c;
        c = Boolean.compare(b.packageName.startsWith("org.chromium.webapk."), a.packageName.startsWith("org.chromium.webapk."));
        if (c != 0) return c;
        c = a.label.toLowerCase(Locale.ROOT).compareTo(b.label.toLowerCase(Locale.ROOT));
        if (c != 0) return c;
        return a.packageName.compareTo(b.packageName);
      }
    });
    return out;
  }

  static Intent defaultBrowserIntent(Context context, String url) {
    Intent intent = viewIntent(url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    // A stable caller ID asks Chromium-family browsers such as Edge to reuse the
    // notification-created tab. The browser owns the final tab-selection policy.
    intent.putExtra(Browser.EXTRA_APPLICATION_ID, context.getPackageName());
    return intent;
  }

  private static Intent targetIntent(Context context, Target target, String url) {
    if (target.webApp) {
      return viewIntent(url)
        .setPackage(target.packageName)
        .setClassName(target.packageName, target.activityName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }
    return defaultBrowserIntent(context, url)
      .setPackage(target.packageName)
      .setClassName(target.packageName, target.activityName);
  }

  public static List<Intent> buildCandidates(Context context, String url, String preferredPackage) {
    Uri uri = url == null ? null : Uri.parse(url);
    if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
      return Collections.emptyList();
    }
    List<Target> targets = resolveTargets(context, url);
    List<Intent> intents = new ArrayList<>();
    Set<String> addedPackages = new HashSet<>();
    String pref = preferredPackage == null ? "" : preferredPackage.trim();
    if (!pref.isEmpty()) {
      for (Target target : targets) {
        if (pref.equals(target.packageName)) {
          intents.add(targetIntent(context, target, url));
          addedPackages.add(target.packageName);
          break;
        }
      }
    }
    for (Target target : targets) {
      if (target.webApp && addedPackages.add(target.packageName)) {
        intents.add(targetIntent(context, target, url));
      }
    }
    if (Build.VERSION.SDK_INT >= 30) {
      intents.add(viewIntent(url).addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK
          | Intent.FLAG_ACTIVITY_SINGLE_TOP
          | Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER
          | Intent.FLAG_ACTIVITY_REQUIRE_DEFAULT
      ));
    }
    intents.add(defaultBrowserIntent(context, url));
    return intents;
  }

  public static boolean open(Context context, String url, String preferredPackage) {
    for (Intent candidate : buildCandidates(context, url, preferredPackage)) {
      try {
        context.startActivity(candidate);
        return true;
      } catch (ActivityNotFoundException | SecurityException ignored) {
        // Try the next matching web app or fall back to the default browser.
      }
    }
    return false;
  }

  public static String describeMode(Context context, String baseUrl, String preferredPackage) {
    if (baseUrl == null || baseUrl.trim().isEmpty()) {
      return "通知打开目标：自动（配对后检测桌面 Web 应用）";
    }
    List<Target> targets = resolveTargets(context, baseUrl);
    Target firstWebApp = (!targets.isEmpty() && targets.get(0).webApp) ? targets.get(0) : null;
    String pref = preferredPackage == null ? "" : preferredPackage.trim();
    if (!pref.isEmpty()) {
      for (Target target : targets) {
        if (pref.equals(target.packageName)) {
          return "通知打开目标：已固定为 " + target.label + (target.webApp ? "（桌面 Web 应用）" : "（浏览器）");
        }
      }
      return firstWebApp != null
        ? "通知打开目标：原固定应用不可用，将优先打开桌面 Web 应用（" + firstWebApp.label + "）"
        : "通知打开目标：原固定应用不可用，将回退默认浏览器";
    }
    return firstWebApp != null
      ? "通知打开目标：自动（优先桌面 Web 应用：" + firstWebApp.label + "）"
      : "通知打开目标：自动（未检测到独立桌面 Web 应用，将回退默认浏览器）";
  }
}
