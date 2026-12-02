package io.github.anabelle2001.linoleum.gtk;

import io.github.anabelle2001.linoleum.core.QrCodes;
import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileText;
import io.github.anabelle2001.linoleum.core.api.TileCloudClient;
import java.util.Arrays;
import java.util.List;
import org.gnome.gdk.MemoryFormat;
import org.gnome.gdk.MemoryTexture;
import org.gnome.glib.GLib;
import org.gnome.gtk.Align;
import org.gnome.gtk.Box;
import org.gnome.gtk.Button;
import org.gnome.gtk.Entry;
import org.gnome.gtk.HeaderBar;
import org.gnome.gtk.Label;
import org.gnome.gtk.Orientation;
import org.gnome.gtk.PasswordEntry;
import org.gnome.gtk.Picture;
import org.gnome.gtk.ScrolledWindow;
import org.gnome.gtk.TextIter;
import org.gnome.gtk.TextView;
import org.gnome.gtk.Widget;
import org.gnome.gtk.Window;
import org.gnome.gtk.WrapMode;

/** Small modal windows. GTK 4 without libadwaita, so these are plain Gtk.Windows. */
final class Dialogs {
    private Dialogs() {}

    private static Window modal(Window parent, String title, Widget body) {
        Window w = new Window();
        w.setTitle(title);
        w.setModal(true);
        w.setTransientFor(parent);
        w.setDefaultSize(420, -1);
        HeaderBar header = new HeaderBar();
        w.setTitlebar(header);
        body.setMarginTop(16);
        body.setMarginBottom(16);
        body.setMarginStart(16);
        body.setMarginEnd(16);
        w.setChild(body);
        return w;
    }

    private static Label wrapped(String text, String css) {
        Label l = new Label(text);
        l.setWrap(true);
        l.setXalign(0);
        if (css != null) l.addCssClass(css);
        return l;
    }

    static void addFromText(Window parent, TileManager manager) {
        Box box = new Box(Orientation.VERTICAL, 12);
        box.append(wrapped("Scan a Linoleum QR code with any QR scanner app, then paste its text here. "
                + "You can paste several lines at once.", null));
        TextView text = new TextView();
        text.setWrapMode(WrapMode.CHAR);
        text.setMonospace(true);
        ScrolledWindow sw = new ScrolledWindow();
        sw.setMinContentHeight(120);
        sw.setChild(text);
        box.append(sw);
        Label error = wrapped("", "error");
        error.setVisible(false);
        box.append(error);
        Button add = Button.withLabel("Add");
        add.addCssClass("suggested-action");
        add.setHalign(Align.END);
        box.append(add);
        Window w = modal(parent, "Add tile", box);
        add.onClicked(() -> {
            TextIter start = new TextIter(), end = new TextIter();
            text.getBuffer().getBounds(start, end);
            try {
                List<Tile> tiles = TileText.decodeAll(text.getBuffer().getText(start, end, false));
                if (tiles.isEmpty()) throw new IllegalArgumentException("Nothing to add.");
                manager.add(tiles);
                w.close();
            } catch (Exception e) {
                error.setText(e.getMessage());
                error.setVisible(true);
            }
        });
        w.present();
    }

    static void importFromAccount(Window parent, TileManager manager) {
        Box box = new Box(Orientation.VERTICAL, 12);
        box.append(wrapped("This contacts Tile's servers once to download your tiles' secret keys. "
                + "It is the only thing in Linoleum that uses the internet. "
                + "Your email and password are sent only to Tile and are not saved.", null));
        Entry email = new Entry();
        PasswordEntry password = new PasswordEntry();
        password.setShowPeekIcon(true);
        box.append(wrapped("Email", null));
        box.append(email);
        box.append(wrapped("Password", null));
        box.append(password);
        Label result = wrapped("", null);
        result.setVisible(false);
        box.append(result);
        Button go = Button.withLabel("Import");
        go.addCssClass("suggested-action");
        go.setHalign(Align.END);
        box.append(go);
        Window w = modal(parent, "Import from Tile account", box);
        go.onClicked(() -> {
            String mail = email.getText().trim();
            char[] pw = password.getText().toCharArray();
            password.setText("");
            go.setSensitive(false);
            result.setText("Contacting Tile…");
            result.setVisible(true);
            Thread t = new Thread(() -> {
                String msg;
                try {
                    TileCloudClient.Result r = TileCloudClient.fetchTiles(mail, pw);
                    GLib.idleAddOnce(() -> {
                        try {
                            if (!r.tiles.isEmpty()) manager.add(r.tiles);
                        } catch (Exception e) {
                            result.setText("Could not save: " + e.getMessage());
                        }
                    });
                    StringBuilder sb = new StringBuilder("Imported " + r.tiles.size() + " tile(s).");
                    for (String s : r.skipped) sb.append("\nSkipped ").append(s);
                    msg = sb.toString();
                } catch (Exception e) {
                    msg = e.getMessage();
                } finally {
                    Arrays.fill(pw, '\0');
                }
                String m = msg;
                GLib.idleAddOnce(() -> {
                    result.setText(m);
                    go.setSensitive(true);
                });
            }, "tile-import");
            t.setDaemon(true);
            t.start();
        });
        w.present();
    }

    static void tileDetails(Window parent, TileManager manager, Tile tile) {
        Box box = new Box(Orientation.VERTICAL, 12);
        String text = TileText.encode(tile);

        QrCodes.Grid g = QrCodes.encode(text);
        int scale = 6, n = g.size() * scale;
        byte[] gray = g.gray(scale);
        byte[] rgb = new byte[gray.length * 3];
        for (int i = 0; i < gray.length; i++) rgb[3 * i] = rgb[3 * i + 1] = rgb[3 * i + 2] = gray[i];
        Picture qr = Picture.forPaintable(new MemoryTexture(n, n, MemoryFormat.R8G8B8, rgb, (long) n * 3));
        qr.setSizeRequest(280, 280);
        qr.setCanShrink(true);
        box.append(qr);

        box.append(wrapped("Scan this with any QR app on your other device and paste the text into Linoleum there. "
                + "It contains this tile's secret key: anyone with it can ring and track this tile.", "dim-label"));
        StringBuilder info = new StringBuilder("Tile ID " + tile.id());
        if (tile.model() != null) info.append(" · ").append(tile.model());
        if (tile.firmware() != null) info.append(" · fw ").append(tile.firmware());
        Label id = wrapped(info.toString(), "dim-label");
        id.setSelectable(true);
        box.append(id);

        Entry name = new Entry();
        name.setText(tile.name());
        Box buttons = new Box(Orientation.HORIZONTAL, 8);
        Button copy = Button.withLabel("Copy text");
        Button save = Button.withLabel("Rename");
        Button remove = Button.withLabel("Remove");
        remove.addCssClass("destructive-action");
        buttons.append(copy);
        buttons.append(save);
        buttons.append(remove);
        box.append(name);
        box.append(buttons);

        Window w = modal(parent, tile.name(), box);
        copy.onClicked(() -> w.getClipboard().setText(text));
        save.onClicked(() -> {
            try {
                manager.rename(tile, name.getText());
                w.close();
            } catch (Exception e) {
                name.setText(e.getMessage());
            }
        });
        remove.onClicked(() -> {
            try {
                manager.remove(tile);
                w.close();
            } catch (Exception e) {
                name.setText(e.getMessage());
            }
        });
        w.present();
    }
}
