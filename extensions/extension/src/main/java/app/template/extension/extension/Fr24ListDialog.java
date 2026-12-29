package app.template.extension.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The dialogs for an airport's saved audio streams and cameras. */
final class Fr24ListDialog {
    /** What differs between audio streams and cameras. */
    interface Kind {
        String prefs();

        String title();

        String nameHint();

        String help();

        String error();

        /** The address in the form it is saved, or null when it cannot be used. */
        String clean(String address);

        /** An entry that is always listed and cannot be edited, or null. */
        Fr24SavedList.Item builtIn(String airport);

        void use(Activity activity, String airport, Fr24SavedList.Item item);

        boolean isInUse(String airport, Fr24SavedList.Item item);

        void removed(String airport, Fr24SavedList.Item item);
    }

    private Fr24ListDialog() {
    }

    /** The saved addresses. Tap one to use it, or its pencil to change it. */
    static void choose(Activity activity, Kind kind, String airport) {
        Fr24SavedList list = new Fr24SavedList(activity, kind.prefs(), airport);
        Fr24SavedList.Item builtIn = kind.builtIn(airport);
        if (list.items.isEmpty() && builtIn == null) {
            edit(activity, kind, airport, null);
            return;
        }
        List<Fr24SavedList.Item> shown = new ArrayList<>(list.items);
        Fr24SavedList.Item current = list.current();
        if (builtIn != null) {
            shown.add(0, builtIn);
            if (current == null || !list.isSelected(current.url)) {
                current = builtIn;
            }
        }
        Context themed = themed(activity);
        LinearLayout rows = new LinearLayout(themed);
        rows.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(themed);
        scroll.addView(rows);
        AlertDialog dialog = new AlertDialog.Builder(themed)
            .setTitle(kind.title() + " for " + Fr24AirportStreams.nameOf(airport))
            .setView(scroll)
            .setPositiveButton("Add", (d, which) -> edit(activity, kind, airport, null))
            .setNeutralButton("Backup", (d, which) -> Fr24Backup.menu(activity))
            .setNegativeButton("Close", null)
            .create();
        for (Fr24SavedList.Item item : shown) {
            LinearLayout row = new LinearLayout(themed);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(activity, 24), 0, dp(activity, 8), 0);

            LinearLayout texts = new LinearLayout(themed);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(0, dp(activity, 10), 0, dp(activity, 10));
            texts.addView(line(themed, (item == current ? "\u25CF  " : "") + item.title(), 16, 1f));
            if (!item.name.isEmpty()) {
                texts.addView(line(themed, item.url, 12, 0.7f));
            }
            texts.setOnClickListener(v -> {
                dialog.dismiss();
                list.select(item);
                kind.use(activity, airport, item);
            });
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

            rows.addView(row);
            if (item == builtIn) {
                continue;
            }
            TextView pencil = line(themed, "\u270E", 20, 1f);
            pencil.setGravity(Gravity.CENTER);
            pencil.setContentDescription("Edit " + item.title());
            pencil.setOnClickListener(v -> {
                dialog.dismiss();
                edit(activity, kind, airport, item.url);
            });
            row.addView(pencil, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
        }
        dialog.show();
    }

    /** Changes the entry with the given address, or adds one when it is null. */
    static void edit(Activity activity, Kind kind, String airport, String url) {
        Fr24SavedList list = new Fr24SavedList(activity, kind.prefs(), airport);
        Fr24SavedList.Item found = null;
        for (Fr24SavedList.Item item : list.items) {
            if (item.url.equals(url)) {
                found = item;
            }
        }
        final Fr24SavedList.Item editing = found;
        Context themed = themed(activity);
        EditText address = field(themed, "https://", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText name = field(themed, kind.nameHint(),
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        if (editing != null) {
            address.setText(editing.url);
            name.setText(editing.name);
        }
        LinearLayout form = new LinearLayout(themed);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(activity, 20), 0, dp(activity, 20), 0);
        form.addView(address);
        form.addView(name);
        AlertDialog.Builder builder = new AlertDialog.Builder(themed)
            .setTitle((editing == null ? "Add " : "Edit ") + kind.title().toLowerCase(Locale.ROOT) + " for " + airport)
            .setMessage(editing != null ? null : kind.help())
            .setView(form)
            .setPositiveButton(editing == null ? "Save and play" : "Save", null)
            .setNegativeButton("Cancel", null);
        if (editing != null) {
            builder.setNeutralButton("Delete", (d, which) -> {
                list.remove(editing);
                kind.removed(airport, editing);
                if (!list.items.isEmpty()) {
                    choose(activity, kind, airport);
                }
            });
        } else {
            builder.setNeutralButton("Backup", (d, which) -> Fr24Backup.menu(activity));
        }
        AlertDialog dialog = builder.create();
        dialog.show();
        // Set here so that a bad address keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String[] pasted = Fr24SavedList.split(address.getText().toString());
            String clean = kind.clean(pasted[1]);
            if (clean == null) {
                address.setError(kind.error());
                return;
            }
            String label = name.getText().toString().trim();
            boolean refresh = editing != null && kind.isInUse(airport, editing) && !editing.url.equals(clean);
            Fr24SavedList.Item saved = list.put(editing, label.isEmpty() ? pasted[0] : label, clean);
            dialog.dismiss();
            if (editing == null) {
                list.select(saved);
                kind.use(activity, airport, saved);
            } else {
                if (refresh) {
                    kind.use(activity, airport, saved);
                }
                choose(activity, kind, airport);
            }
        });
    }

    /** The dialog's own theme, or its fields take the app's colours and are unreadable. */
    private static Context themed(Activity activity) {
        return new ContextThemeWrapper(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private static EditText field(Context themed, String hint, int type) {
        EditText field = new EditText(themed);
        field.setInputType(type);
        field.setSingleLine(true);
        field.setSelectAllOnFocus(true);
        field.setHint(hint);
        return field;
    }

    private static TextView line(Context themed, String text, int size, float alpha) {
        TextView view = new TextView(themed);
        view.setText(text);
        view.setTextSize(size);
        view.setAlpha(alpha);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        TypedValue colour = new TypedValue();
        themed.getTheme().resolveAttribute(android.R.attr.textColorPrimary, colour, true);
        view.setTextColor(themed.getColorStateList(colour.resourceId));
        return view;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
