package io.github.dshnotify.client;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.provider.Browser;
import androidx.test.core.app.ApplicationProvider;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WebAppLauncherTest {
  private static final String URL = "https://dsh.example/#dsh-notify-session=session-42";
  private Context context;
  private ShadowPackageManager shadowPm;

  @Before public void setUp() {
    context = ApplicationProvider.getApplicationContext();
    shadowPm = Shadows.shadowOf(context.getPackageManager());
  }

  private void registerHandler(String pkg, String cls, String label, String host) {
    ApplicationInfo app = new ApplicationInfo();
    app.packageName = pkg;
    app.enabled = true;
    PackageInfo pi = new PackageInfo();
    pi.packageName = pkg;
    pi.applicationInfo = app;
    ActivityInfo ai = new ActivityInfo();
    ai.packageName = pkg;
    ai.name = cls;
    ai.applicationInfo = app;
    ai.exported = true;
    ai.enabled = true;
    ai.nonLocalizedLabel = label;
    pi.activities = new ActivityInfo[]{ai};
    shadowPm.addOrUpdateActivity(ai);

    ComponentName cn = new ComponentName(pkg, cls);
    IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
    filter.addCategory(Intent.CATEGORY_DEFAULT);
    filter.addCategory(Intent.CATEGORY_BROWSABLE);
    filter.addDataScheme("https");
    if (host != null) filter.addDataAuthority(host, null);
    shadowPm.addIntentFilterForActivity(cn, filter);
  }

  @Test public void prefersWebApkOverWrapperAndBrowsers() {
    registerHandler("com.microsoft.emmx", "com.microsoft.ruby.Main", "Edge", null);
    registerHandler("com.android.chrome", "com.google.android.apps.chrome.Main", "Chrome", null);
    registerHandler("io.example.wrapper", "io.example.wrapper.Main", "DSH Wrapper", "dsh.example");
    registerHandler("org.chromium.webapk.a1234", "org.chromium.webapk.shell_apk.h2o.H2OOpaqueMainActivity", "DSH", "dsh.example");

    List<Intent> candidates = WebAppLauncher.buildCandidates(context, URL, "");
    assertTrue(candidates.size() >= 3);
    assertEquals("org.chromium.webapk.a1234", candidates.get(0).getPackage());
    assertEquals("dsh-notify-session=session-42", candidates.get(0).getData().getFragment());
    assertTrue((candidates.get(0).getFlags() & Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0);
    assertNull(candidates.get(0).getStringExtra(Browser.EXTRA_APPLICATION_ID));
    assertEquals("io.example.wrapper", candidates.get(1).getPackage());

    Intent fallback = candidates.get(candidates.size() - 1);
    assertNull(fallback.getPackage());
    assertEquals(context.getPackageName(), fallback.getStringExtra(Browser.EXTRA_APPLICATION_ID));
    assertTrue(WebAppLauncher.describeMode(context, "https://dsh.example/", "").contains("桌面 Web 应用：DSH"));
  }

  @Test public void fallsBackToDefaultBrowserWhenOnlyBrowsersExist() {
    registerHandler("com.microsoft.emmx", "com.microsoft.ruby.Main", "Edge", null);
    List<Intent> candidates = WebAppLauncher.buildCandidates(context, URL, "");
    Intent last = candidates.get(candidates.size() - 1);
    assertNull(last.getPackage());
    assertEquals(context.getPackageName(), last.getStringExtra(Browser.EXTRA_APPLICATION_ID));
    assertTrue(candidates.stream().noneMatch(i -> "com.microsoft.emmx".equals(i.getPackage())));
    assertTrue(WebAppLauncher.describeMode(context, "https://dsh.example/", "").contains("回退默认浏览器"));
  }

  @Test public void respectsPinnedBrowserAndRecoversWhenMissing() {
    registerHandler("com.microsoft.emmx", "com.microsoft.ruby.Main", "Edge", null);
    registerHandler("org.chromium.webapk.a1234", "org.chromium.webapk.shell_apk.h2o.H2OOpaqueMainActivity", "DSH", "dsh.example");

    List<Intent> pinned = WebAppLauncher.buildCandidates(context, URL, "com.microsoft.emmx");
    assertEquals("com.microsoft.emmx", pinned.get(0).getPackage());
    assertEquals(context.getPackageName(), pinned.get(0).getStringExtra(Browser.EXTRA_APPLICATION_ID));
    assertTrue(WebAppLauncher.describeMode(context, "https://dsh.example/", "com.microsoft.emmx").contains("已固定为 Edge"));

    List<Intent> missing = WebAppLauncher.buildCandidates(context, URL, "org.chromium.webapk.removed");
    assertEquals("org.chromium.webapk.a1234", missing.get(0).getPackage());
    assertTrue(WebAppLauncher.describeMode(context, "https://dsh.example/", "org.chromium.webapk.removed").contains("原固定应用不可用"));
  }

  @Test public void rejectsNonHttpsAndRoutesNotificationViaInternalActivity() {
    assertTrue(WebAppLauncher.buildCandidates(context, "http://dsh.example/", "").isEmpty());
    Intent click = PushService.notificationOpen(context, URL);
    assertEquals(OpenTargetActivity.ACTION_OPEN, click.getAction());
    assertEquals(OpenTargetActivity.class.getName(), click.getComponent().getClassName());
    assertEquals(URL, click.getStringExtra(OpenTargetActivity.EXTRA_URL));
  }
}
