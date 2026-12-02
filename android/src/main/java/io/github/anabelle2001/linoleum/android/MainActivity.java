package io.github.anabelle2001.linoleum.android;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputLayout;
import io.github.anabelle2001.linoleum.core.QrCodes;
import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileEvent;
import io.github.anabelle2001.linoleum.core.TileText;
import java.util.List;

/** The tile list. Material 3 with dynamic color (ADR-0003). */
public final class MainActivity extends AppCompatActivity implements Tiles.Listener {
    private static final int PERMISSIONS = 1;
    private static final String[] BLUETOOTH = {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};

    private Tiles tiles;
    private Adapter adapter;
    private TextView banner;
    private TextView empty;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            adapter.notifyDataSetChanged();
            main.postDelayed(this, 5_000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        DynamicColors.applyToActivityIfAvailable(this);
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        banner = findViewById(R.id.banner);
        empty = findViewById(R.id.empty);
        tiles = new Tiles(this);
        tiles.setListener(this);
        adapter = new Adapter();
        RecyclerView list = findViewById(R.id.list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        findViewById(R.id.add).setOnClickListener(v -> showAddDialog(null));
        handleIntent(getIntent());
        changed();
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    /** A QR scanner may open {@code linoleum:tile?…} directly or share it as text. */
    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Uri data = intent.getData();
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && data != null) {
            showAddDialog(data.toString());
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            showAddDialog(intent.getStringExtra(Intent.EXTRA_TEXT));
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (hasPermissions()) startScanning();
        else requestPermissions(BLUETOOTH, PERMISSIONS);
        main.post(tick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        main.removeCallbacks(tick);
        tiles.shutdown();
    }

    private boolean hasPermissions() {
        for (String p : BLUETOOTH) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] perms, @NonNull int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == PERMISSIONS && hasPermissions()) startScanning();
        else showBanner(getString(R.string.need_permission));
    }

    private void startScanning() {
        String problem = tiles.startScan();
        showBanner(problem);
    }

    private void showBanner(String text) {
        banner.setText(text);
        banner.setVisibility(text == null ? View.GONE : View.VISIBLE);
    }

    @Override
    public void changed() {
        empty.setVisibility(tiles.list().isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    @Override
    public void event(Tile tile, TileEvent e) {
        if (e instanceof TileEvent.Failure) {
            Snackbar.make(findViewById(R.id.root), tile.name() + ": " + ((TileEvent.Failure) e).message,
                    Snackbar.LENGTH_LONG).show();
        } else if (e == TileEvent.Simple.DOUBLE_PRESS) {
            Snackbar.make(findViewById(R.id.root), tile.name() + " is looking for this phone", Snackbar.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ dialogs

    private void showAddDialog(String prefill) {
        View v = LayoutInflater.from(this).inflate(R.layout.dialog_add, null);
        EditText input = v.findViewById(R.id.input);
        TextInputLayout layout = v.findViewById(R.id.input_layout);
        if (prefill != null) input.setText(prefill);
        androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.add_tile)
                .setView(v)
                .setPositiveButton(R.string.add, null)
                .setNegativeButton(R.string.cancel, null)
                .show();
        d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            try {
                List<Tile> parsed = TileText.decodeAll(String.valueOf(input.getText()));
                if (parsed.isEmpty()) throw new IllegalArgumentException("Nothing to add.");
                tiles.add(parsed);
                d.dismiss();
            } catch (Exception e) {
                layout.setError(e.getMessage());
            }
        });
    }

    private void showShareDialog(Tile t) {
        String text = TileText.encode(t);
        View v = LayoutInflater.from(this).inflate(R.layout.dialog_qr, null);
        ((ImageView) v.findViewById(R.id.qr)).setImageBitmap(qrBitmap(text));
        StringBuilder info = new StringBuilder("Tile ID ").append(t.id());
        if (t.model() != null) info.append(" · ").append(t.model());
        if (t.firmware() != null) info.append(" · fw ").append(t.firmware());
        ((TextView) v.findViewById(R.id.details)).setText(info);
        new MaterialAlertDialogBuilder(this)
                .setTitle(t.name())
                .setView(v)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.copy_text, (d, w) -> {
                    ClipboardManager cm = getSystemService(ClipboardManager.class);
                    ClipData clip = ClipData.newPlainText("Linoleum tile", text);
                    android.os.PersistableBundle extras = new android.os.PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true); // hide from clipboard previews
                    clip.getDescription().setExtras(extras);
                    cm.setPrimaryClip(clip);
                })
                .show();
    }

    private static Bitmap qrBitmap(String text) {
        QrCodes.Grid g = QrCodes.encode(text);
        int scale = 8, n = g.size() * scale;
        int[] px = new int[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) px[y * n + x] = g.dark(x / scale, y / scale) ? Color.BLACK : Color.WHITE;
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
    }

    private void showRenameDialog(Tile t) {
        View v = LayoutInflater.from(this).inflate(R.layout.dialog_add, null);
        EditText input = v.findViewById(R.id.input);
        ((TextInputLayout) v.findViewById(R.id.input_layout)).setHint(R.string.rename);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMinLines(1);
        input.setText(t.name());
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.rename)
                .setView(v)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        tiles.rename(t, String.valueOf(input.getText()));
                    } catch (Exception e) {
                        event(t, new TileEvent.Failure(e.getMessage()));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void confirmRemove(Tile t) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.remove) + " " + t.name() + "?")
                .setMessage("This deletes its key from this phone. You can add it again from its QR code.")
                .setPositiveButton(R.string.remove, (d, w) -> {
                    try {
                        tiles.remove(t);
                    } catch (Exception e) {
                        event(t, new TileEvent.Failure(e.getMessage()));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    static String statusText(Tiles.Status s) {
        String seen;
        if (s.lastSeenMillis == 0) {
            seen = "Not seen yet";
        } else {
            long ago = (System.currentTimeMillis() - s.lastSeenMillis) / 1000;
            String when = ago < 10 ? "just now" : ago < 120 ? ago + " s ago" : ago / 60 + " min ago";
            seen = (ago < 60 ? "Nearby" : "Last seen") + " · " + when + (s.rssi != null ? " · " + s.rssi + " dBm" : "");
        }
        return s.activity == null ? seen : seen + "\n" + s.activity;
    }

    // ------------------------------------------------------------------ list

    private final class Adapter extends RecyclerView.Adapter<Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_tile, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            Tile t = tiles.list().get(position);
            Tiles.Status s = tiles.status(t);
            h.name.setText(t.name());
            h.status.setText(statusText(s));
            h.ring.setText(s.ringing ? R.string.stop : R.string.ring);
            h.ring.setOnClickListener(v -> {
                if (!hasPermissions()) {
                    requestPermissions(BLUETOOTH, PERMISSIONS);
                } else if (s.ringing) {
                    tiles.stop(t);
                } else {
                    tiles.ring(t);
                }
            });
            h.more.setOnClickListener(v -> {
                PopupMenu menu = new PopupMenu(MainActivity.this, v);
                menu.getMenu().add(R.string.share).setOnMenuItemClickListener(i -> {
                    showShareDialog(t);
                    return true;
                });
                menu.getMenu().add(R.string.rename).setOnMenuItemClickListener(i -> {
                    showRenameDialog(t);
                    return true;
                });
                menu.getMenu().add(R.string.remove).setOnMenuItemClickListener(i -> {
                    confirmRemove(t);
                    return true;
                });
                menu.show();
            });
        }

        @Override
        public int getItemCount() {
            return tiles.list().size();
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView status;
        final MaterialButton ring;
        final MaterialButton more;

        Holder(View v) {
            super(v);
            name = v.findViewById(R.id.name);
            status = v.findViewById(R.id.status);
            ring = v.findViewById(R.id.ring);
            more = v.findViewById(R.id.more);
        }
    }
}
