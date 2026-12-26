package com.wl.orders;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.Locale;

public class SaleActivity extends AppCompatActivity {
    private JSONArray items;
    private LinearLayout list;
    private TextView total;
    private android.view.View save;
    private JSONObject stock;   // product id -> pieces in stock, null until loaded

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_sale);
        EditText name = findViewById(R.id.saleName);
        EditText phone = findViewById(R.id.salePhone);
        list = findViewById(R.id.saleList);
        total = findViewById(R.id.saleTotal);
        save = findViewById(R.id.saleBar);
        findViewById(R.id.saleBack).setOnClickListener(v -> finish());
        save.setOnClickListener(v -> showBill(name.getText().toString().trim(), phone.getText().toString().trim()));
        items = Cart.load(this);
        render();
        loadStock();
    }

    private void loadStock() {
        StringBuilder ids = new StringBuilder();
        for (int i = 0; i < items.length(); i++) {
            ids.append(i == 0 ? "" : ",").append(items.optJSONObject(i).optInt("product_id"));
        }
        if (ids.length() == 0) return;
        new QrManager(this, new SessionManager(this).getToken()).stockCount(ids.toString(), new ApiCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                stock = response.optJSONObject("stock");
                if (stock == null) toast(response.optString("message", "Couldn't load stock"));
                render();
            }

            @Override
            public void onError(String message) {
                toast("Couldn't load stock: " + message);
            }
        });
    }

    private int limit(JSONObject line) {
        return stock == null ? Integer.MAX_VALUE : stock.optInt(String.valueOf(line.optInt("product_id")));
    }

    private void warn(TextView text, JSONObject line, boolean show) {
        text.setText("Limit is " + limit(line) + " (in stock)");
        text.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private void render() {
        list.removeAllViews();
        for (int i = 0; i < items.length(); i++) {
            final int index = i;
            JSONObject line = items.optJSONObject(i);
            android.view.View row = getLayoutInflater().inflate(R.layout.item_sale_line, list, false);
            ((TextView) row.findViewById(R.id.lineName)).setText(line.optString("name"));
            loadPhoto(row.findViewById(R.id.lineImage), line.optString("img"));
            EditText price = row.findViewById(R.id.linePrice);
            price.setText(line.optString("price"));
            price.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void afterTextChanged(Editable s) { put(line, "price", s.toString()); }
            });
            TextView qty = row.findViewById(R.id.lineQty);
            qty.setText(String.valueOf(line.optInt("qty")));
            TextView over = row.findViewById(R.id.lineWarn);
            warn(over, line, line.optInt("qty") > limit(line));
            row.findViewById(R.id.lineMinus).setOnClickListener(v -> step(line, qty, over, -1));
            row.findViewById(R.id.linePlus).setOnClickListener(v -> step(line, qty, over, 1));
            row.findViewById(R.id.lineRemove).setOnClickListener(v -> {
                items.remove(index);
                Cart.save(this, items);
                render();
            });
            list.addView(row);
        }
        showTotal();
    }

    private void step(JSONObject line, TextView qty, TextView over, int by) {
        int max = limit(line);
        int n = line.optInt("qty") + by;
        boolean tooMany = n > max;
        if (tooMany && by > 0) n = max;
        n = Math.max(1, n);
        qty.setText(String.valueOf(n));
        put(line, "qty", n);
        warn(over, line, tooMany);
    }

    private void put(JSONObject line, String key, Object value) {
        try {
            line.put(key, value);
        } catch (JSONException ignored) { }
        Cart.save(this, items);
        showTotal();
    }

    private void showTotal() {
        double sum = 0;
        for (int i = 0; i < items.length(); i++) {
            JSONObject line = items.optJSONObject(i);
            sum += line.optDouble("price", 0) * line.optInt("qty");
        }
        total.setText(String.format(Locale.US, "Rs. %.2f", sum));
        save.setEnabled(items.length() > 0);
        save.setAlpha(items.length() > 0 ? 1f : 0.5f);
    }

    /** The bill to check. Nothing is sent to the server until Confirm is tapped. */
    private void showBill(String name, String phone) {
        if (stock == null) {
            toast("Stock not loaded yet");
            loadStock();
            return;
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject line = items.optJSONObject(i);
            if (line.optInt("qty") > limit(line)) {
                toast(line.optString("name") + ": limit is " + limit(line));
                return;
            }
            if (!(line.optDouble("price", 0) > 0)) {
                toast("Enter the amount for " + line.optString("name"));
                return;
            }
        }
        ImageView view = new ImageView(this);
        view.setImageBitmap(BillImage.draw(this, items, name, 0));
        view.setAdjustViewBounds(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setView(scroll)
                .setNegativeButton("Back", null)
                .setPositiveButton("Confirm", (dialog, which) -> send(name, phone))
                .show();
    }

    private void send(String name, String phone) {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name).put("phone", phone).put("items", items);
        } catch (JSONException e) {
            return;
        }
        save.setEnabled(false);
        new QrManager(this, new SessionManager(this).getToken()).addSale(body, new ApiCallback() {
            @Override
            public void onSuccess(JSONObject response) {
                toast(response.optString("message"));
                if (response.optBoolean("success")) {
                    Cart.save(SaleActivity.this, new JSONArray());
                    android.graphics.Bitmap bill =
                            BillImage.draw(SaleActivity.this, items, name, response.optInt("invoice_id"));
                    LastBill.save(SaleActivity.this, bill, phone);
                    LastBill.show(SaleActivity.this, bill, phone, SaleActivity.this::finish);
                } else {
                    save.setEnabled(true);
                }
            }

            @Override
            public void onError(String message) {
                toast(message);
                save.setEnabled(true);
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    /** The product photo; a box icon if this line has none. */
    private void loadPhoto(ImageView view, String url) {
        if (url.isEmpty()) {
            view.setImageResource(R.drawable.ic_box);
            return;
        }
        VolleySingleton.getInstance(getApplicationContext()).getImageLoader().get(url,
                com.android.volley.toolbox.ImageLoader.getImageListener(view, R.drawable.ic_box, R.drawable.ic_box),
                300, 300);
    }
}
