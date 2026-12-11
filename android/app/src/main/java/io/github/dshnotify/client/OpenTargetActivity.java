package io.github.dshnotify.client;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Not exported. Resolves the installed desktop web app at tap time with browser fallback. */
public final class OpenTargetActivity extends Activity {
  static final String ACTION_OPEN = "io.github.dshnotify.client.OPEN";
  static final String EXTRA_URL = "url";

  @Override protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    try {
      Intent incoming = getIntent();
      if (incoming == null || !ACTION_OPEN.equals(incoming.getAction())) return;
      String url = incoming.getStringExtra(EXTRA_URL);
      DevicePrefs prefs = new DevicePrefs(this);
      if (!prefs.paired() || url == null || !Links.allowed(prefs.base(), url)) return;
      WebAppLauncher.open(this, url, prefs.preferredPackage());
    } finally {
      finish();
    }
  }
}
