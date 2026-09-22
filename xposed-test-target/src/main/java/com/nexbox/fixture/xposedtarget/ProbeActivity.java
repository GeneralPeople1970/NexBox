package com.nexbox.fixture.xposedtarget;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Writes only an explicitly requested, unique fixture result inside this guest's files directory. */
public final class ProbeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String result = ProbeState.value() + ",factory=" + ProbeState.factoryObservedHook
                + ",loader=" + ProbeState.customLoaderReady;
        TextView text = new TextView(this);
        text.setText(result);
        setContentView(text);
        String token = getIntent().getStringExtra("probe_token");
        if (token == null || !token.matches("[a-f0-9]{32}")) return;
        File file = new File(getFilesDir(), "xposed-probe-" + token + ".txt");
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(result.getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) { throw new IllegalStateException("Cannot write probe result", error); }
    }
}
