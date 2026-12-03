package com.limelight.foghub;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.text.InputType;
import android.text.TextUtils;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

/** Handset IMEs can pass controller keys to the screen behind the keyboard. */
abstract class FogHubInputActivity extends Activity {
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        boolean confirm = key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_DPAD_CENTER ||
                key == KeyEvent.KEYCODE_ENTER && (event.isFromSource(InputDevice.SOURCE_DPAD) ||
                        event.isFromSource(InputDevice.SOURCE_GAMEPAD));
        if (confirm && getCurrentFocus() instanceof EditText &&
                !getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                new ControllerEditor((EditText) getCurrentFocus()).show();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private static final class ControllerEditor {
        private static final String[] LETTERS = {"abcdefghijklmnopqrstuvwxyz",
                "абвгдеёжзийклмнопрстуфхцчшщъыьэюя", "0123456789.,@_-+!?/:;#%&*=()[]{}<>~^|$'\"`\\№"};
        private static final String[] PAGES = {"ABC", "АБВ", "123"};
        private static final String SHIFT = "⇧", SPACE = "␣", ERASE = "⌫";
        private final EditText field;
        private final boolean number;
        private final ArrayList<String> keys = new ArrayList<>();
        private TextView preview;
        private ArrayAdapter<String> adapter;
        private int page;
        private boolean upper;

        ControllerEditor(EditText field) {
            this.field = field;
            number = (field.getInputType() & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER;
        }

        void show() {
            Context context = field.getContext();
            InputMethodManager ime = (InputMethodManager) context.getSystemService(INPUT_METHOD_SERVICE);
            if (ime != null) ime.hideSoftInputFromWindow(field.getWindowToken(), 0);
            AlertDialog.Builder builder = new AlertDialog.Builder(context, R.style.FogHubCatalogDialog);
            Context themed = builder.getContext();
            LinearLayout body = new LinearLayout(themed);
            body.setOrientation(LinearLayout.VERTICAL);
            preview = new TextView(themed);
            preview.setSingleLine(true);
            preview.setEllipsize(TextUtils.TruncateAt.START);
            preview.setTextSize(20);
            int inset = Math.round(16 * themed.getResources().getDisplayMetrics().density);
            preview.setPadding(inset, 0, inset, inset / 2);
            body.addView(preview, -1, -2);
            updatePreview();

            GridView grid = new GridView(themed);
            grid.setNumColumns(number ? 5 : 8);
            adapter = new ArrayAdapter<String>(themed, android.R.layout.simple_list_item_1, keys) {
                @Override public View getView(int position, View recycled, ViewGroup parent) {
                    TextView cell = (TextView) super.getView(position, recycled, parent);
                    cell.setPadding(0, 0, 0, 0);
                    cell.setGravity(Gravity.CENTER);
                    String key = getItem(position);
                    if (SHIFT.equals(key)) cell.setContentDescription(themed.getString(R.string.foghub_input_shift));
                    else if (SPACE.equals(key)) cell.setContentDescription(themed.getString(R.string.foghub_input_space));
                    else if (ERASE.equals(key)) cell.setContentDescription(themed.getString(R.string.foghub_input_erase));
                    else cell.setContentDescription(null);
                    return cell;
                }
            };
            populate();
            grid.setAdapter(adapter);
            grid.setOnItemClickListener((parent, view, position, id) -> press(keys.get(position)));
            body.addView(grid, -1, -2);
            AlertDialog dialog = builder.setTitle(R.string.foghub_controller_input).setView(body)
                    .setPositiveButton(android.R.string.ok, null).create();
            if (field.getTransformationMethod() instanceof PasswordTransformationMethod) {
                dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            }
            View.OnAttachStateChangeListener watchField = new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) { dialog.dismiss(); }
            };
            field.addOnAttachStateChangeListener(watchField);
            dialog.setOnDismissListener(d -> field.removeOnAttachStateChangeListener(watchField));
            dialog.show();
            grid.requestFocus();
        }

        private void populate() {
            keys.clear();
            String chars = LETTERS[page];
            if (number) {
                int type = field.getInputType();
                chars = "0123456789";
                if ((type & InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0) chars += ".,";
                if ((type & InputType.TYPE_NUMBER_FLAG_SIGNED) != 0) chars += "-";
            }
            if (upper) chars = chars.toUpperCase(Locale.ROOT);
            for (int i = 0; i < chars.length(); i++) keys.add(chars.substring(i, i + 1));
            if (!number) {
                keys.add(PAGES[(page + 1) % PAGES.length]);
                if (page != 2) keys.add(SHIFT);
                keys.add(SPACE);
            }
            keys.add(ERASE);
            adapter.notifyDataSetChanged();
        }

        private void press(String key) {
            if (key.equals(PAGES[(page + 1) % PAGES.length]) || SHIFT.equals(key)) {
                if (SHIFT.equals(key)) upper = !upper;
                else page = (page + 1) % PAGES.length;
                populate();
                return;
            }
            int a = field.getSelectionStart(), b = field.getSelectionEnd();
            int start = a < 0 || b < 0 ? field.length() : Math.min(a, b);
            int end = a < 0 || b < 0 ? field.length() : Math.max(a, b);
            if (ERASE.equals(key) && start == end && start > 0) {
                start = Character.offsetByCodePoints(field.getText(), start, -1);
            }
            int tail = field.length() - end;
            String insertion = ERASE.equals(key) ? "" : SPACE.equals(key) ? " " : key;
            field.getText().replace(start, end, insertion);
            field.setSelection(Math.max(0, field.length() - tail));
            updatePreview();
        }

        private void updatePreview() {
            if (field.getTransformationMethod() instanceof PasswordTransformationMethod) {
                char[] mask = new char[field.length()];
                Arrays.fill(mask, '•');
                preview.setText(new String(mask));
            } else {
                preview.setText(field.getText().toString());
            }
        }
    }
}
