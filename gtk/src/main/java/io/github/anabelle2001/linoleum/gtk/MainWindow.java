package io.github.anabelle2001.linoleum.gtk;

import io.github.anabelle2001.linoleum.core.Tile;
import io.github.anabelle2001.linoleum.core.TileEvent;
import org.gnome.gio.Notification;
import org.gnome.glib.GLib;
import org.gnome.gtk.Align;
import org.gnome.gtk.Application;
import org.gnome.gtk.ApplicationWindow;
import org.gnome.gtk.Box;
import org.gnome.gtk.Button;
import org.gnome.gtk.HeaderBar;
import org.gnome.gtk.Image;
import org.gnome.gtk.Label;
import org.gnome.gtk.ListBox;
import org.gnome.gtk.ListBoxRow;
import org.gnome.gtk.Orientation;
import org.gnome.gtk.PolicyType;
import org.gnome.gtk.ScrolledWindow;
import org.gnome.gtk.SelectionMode;
import org.gnome.pango.EllipsizeMode;

/** The main window: a list of saved tiles with live status and actions. */
final class MainWindow extends ApplicationWindow {
    private final TileManager manager;
    private final ListBox list = new ListBox();
    private final Label banner = new Label("");

    MainWindow(Application app, TileManager manager) {
        super(app);
        this.manager = manager;
        setTitle("Linoleum");
        setIconName(Main.APP_ID);
        setDefaultSize(460, 560);

        HeaderBar header = new HeaderBar();
        Button add = Button.fromIconName("list-add-symbolic");
        add.setTooltipText("Add a tile from text (pasted from a QR code)");
        add.onClicked(() -> Dialogs.addFromText(this, manager));
        Button cloud = Button.fromIconName("folder-download-symbolic");
        cloud.setTooltipText("Import tiles from your Tile account (goes online once)");
        cloud.onClicked(() -> Dialogs.importFromAccount(this, manager));
        header.packStart(add);
        header.packEnd(cloud);
        setTitlebar(header);

        list.setSelectionMode(SelectionMode.NONE);
        list.addCssClass("boxed-list");
        list.setValign(Align.START);
        list.setMarginTop(12);
        list.setMarginBottom(12);
        list.setMarginStart(12);
        list.setMarginEnd(12);

        banner.setWrap(true);
        banner.setMarginTop(8);
        banner.setMarginStart(12);
        banner.setMarginEnd(12);
        banner.addCssClass("dim-label");

        Box content = new Box(Orientation.VERTICAL, 0);
        content.append(banner);
        ScrolledWindow scroller = new ScrolledWindow();
        scroller.setPolicy(PolicyType.NEVER, PolicyType.AUTOMATIC);
        scroller.setVexpand(true);
        scroller.setChild(list);
        content.append(scroller);
        setChild(content);

        manager.onChange(this::rebuild);
        manager.onTileEvent(this::onTileEvent);
        // Refresh "seen … ago" labels.
        GLib.timeoutAddSeconds(GLib.PRIORITY_DEFAULT, 5, () -> {
            rebuild();
            return true;
        });
        onCloseRequest(() -> {
            manager.shutdown();
            return false;
        });
        rebuild();
    }

    private void onTileEvent(Tile t, TileEvent e) {
        if (e == TileEvent.Simple.DOUBLE_PRESS) {
            Notification n = new Notification(t.name() + " is looking for this computer");
            n.setBody("Its button was double-pressed.");
            getApplication().sendNotification("press-" + t.id(), n);
        }
    }

    private void rebuild() {
        list.removeAll();
        banner.setVisible(false);
        if (manager.bluetoothError() != null) {
            banner.setText("Bluetooth unavailable: " + manager.bluetoothError());
            banner.setVisible(true);
        }
        if (manager.tiles().isEmpty()) {
            Label empty = new Label("No tiles yet.\n\nUse + to paste a tile shared from another device,\n"
                    + "or the download button to import from your Tile account once.");
            empty.setJustify(org.gnome.gtk.Justification.CENTER);
            empty.setMarginTop(48);
            empty.addCssClass("dim-label");
            list.append(empty);
            return;
        }
        for (Tile t : manager.tiles()) list.append(row(t));
    }

    private ListBoxRow row(Tile t) {
        TileManager.Status s = manager.status(t);
        Box box = new Box(Orientation.HORIZONTAL, 12);
        box.setMarginTop(10);
        box.setMarginBottom(10);
        box.setMarginStart(12);
        box.setMarginEnd(12);

        Image icon = Image.fromIconName(Main.APP_ID + "-symbolic");
        icon.setPixelSize(24);
        box.append(icon);

        Box text = new Box(Orientation.VERTICAL, 2);
        text.setHexpand(true);
        Label name = new Label(t.name());
        name.setXalign(0);
        name.addCssClass("heading");
        name.setEllipsize(EllipsizeMode.END);
        Label sub = new Label(statusText(s));
        sub.setXalign(0);
        sub.addCssClass("dim-label");
        sub.setWrap(true);
        text.append(name);
        text.append(sub);
        box.append(text);

        Button ring = Button.withLabel(s.ringing ? "Stop" : "Ring");
        ring.setValign(Align.CENTER);
        if (!s.ringing) ring.addCssClass("suggested-action");
        ring.onClicked(() -> {
            if (s.ringing) manager.stop(t);
            else manager.ring(t);
        });
        box.append(ring);

        Button more = Button.fromIconName("view-more-symbolic");
        more.setValign(Align.CENTER);
        more.addCssClass("flat");
        more.setTooltipText("Share, rename or remove");
        more.onClicked(() -> Dialogs.tileDetails(this, manager, t));
        box.append(more);

        ListBoxRow row = new ListBoxRow();
        row.setChild(box);
        row.setActivatable(false);
        return row;
    }

    static String statusText(TileManager.Status s) {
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
}
