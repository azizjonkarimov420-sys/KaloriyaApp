package uz.kaloriya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_CAMERA = 1;
    private static final int REQ_GALLERY = 2;
    private static final String DEFAULT_MODEL = "gemini-3.8-flash";

    private static final int RED = Color.parseColor("#E8452C");
    private static final int INK = Color.parseColor("#1C1410");
    private static final int BG = Color.parseColor("#FFF8F1");
    private static final int MUTED = Color.parseColor("#7A6A60");
    private static final int GREEN = Color.parseColor("#2F8F4E");

    private SharedPreferences prefs;
    private Uri cameraUri;
    private Bitmap photo;

    private ImageView preview;
    private TextView hint, totalView, macroView, itemsView, tipView, dayView, logView;
    private TextView normView, statusView, planView;
    private ProgressBar dayBar;
    private LinearLayout resultBox;
    private Button analyzeBtn, addBtn;
    private ProgressBar progress;

    private JSONArray lastItems;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private static final String PROMPT =
        "Sen ovqatshunos-dietologsan. Rasmdagi barcha taom va ichimliklarni aniqla, har birining " +
        "porsiyasini grammda baholab, taxminiy kaloriya va makroelementlarini hisobla. O'zbek taomlari " +
        "(osh/palov, somsa, lag'mon, manti, shashlik, non va h.k.) ni yaxshi bil. Nomlarni o'zbek tilida " +
        "(lotin yozuvida) yoz. Faqat JSON qaytar, boshqa matn yozma:\n" +
        "{\"food\":true,\"items\":[{\"name\":\"...\",\"grams\":0,\"kcal\":0,\"protein\":0,\"fat\":0,\"carbs\":0}]," +
        "\"tip\":\"bir jumlali foydali izoh\"}\n" +
        "Agar rasmda ovqat bo'lmasa: {\"food\":false,\"items\":[],\"tip\":\"sababi\"}";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("kaloriya", MODE_PRIVATE);
        if (state != null && state.getString("camUri") != null) {
            cameraUri = Uri.parse(state.getString("camUri"));
        }
        buildUi();
        renderDay();
        if (prefs.getString("key", "").isEmpty()) askKey();
        else if (prefs.getInt("weight", 0) == 0) askProfile();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (cameraUri != null) out.putString("camUri", cameraUri.toString());
    }

    // ---------- UI ----------
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private Button button(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(fg);
        b.setBackground(round(bg, 14));
        b.setMinHeight(dp(52));
        return b;
    }

    private TextView text(float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout.LayoutParams lp(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        return p;
    }

    private void buildUi() {
        getWindow().setStatusBarColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(24), dp(18), dp(40));
        scroll.addView(root);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(30, INK, true);
        title.setText("Kaloriya kamerasi");
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button person = button("👤", Color.WHITE, INK);
        person.setOnClickListener(v -> askProfile());
        head.addView(person, new LinearLayout.LayoutParams(dp(52), dp(52)));
        Button gear = button("⚙", Color.WHITE, INK);
        gear.setOnClickListener(v -> askKey());
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(52), dp(52));
        gp.leftMargin = dp(8);
        head.addView(gear, gp);
        root.addView(head);

        TextView sub = text(15, MUTED, false);
        sub.setText("Ovqatni suratga oling — taomlar va kaloriyasini hisoblab beraman.");
        root.addView(sub, lp(4));

        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setBackground(round(Color.WHITE, 22));
        preview.setClipToOutline(true);
        root.addView(preview, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(280)) {{ topMargin = dp(16); }});

        hint = text(14, MUTED, false);
        hint.setText("Rasm hali tanlanmagan");
        hint.setGravity(Gravity.CENTER);
        root.addView(hint, lp(6));

        LinearLayout row = new LinearLayout(this);
        Button cam = button("📷 Suratga olish", RED, Color.WHITE);
        Button gal = button("🖼 Galereya", Color.WHITE, INK);
        cam.setOnClickListener(v -> openCamera());
        gal.setOnClickListener(v -> openGallery());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        half2.leftMargin = dp(10);
        row.addView(cam, half);
        row.addView(gal, half2);
        root.addView(row, lp(12));

        analyzeBtn = button("Kaloriyani hisoblash", INK, Color.WHITE);
        analyzeBtn.setEnabled(false);
        analyzeBtn.setAlpha(0.4f);
        analyzeBtn.setOnClickListener(v -> analyze());
        root.addView(analyzeBtn, lp(10));

        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        root.addView(progress, lp(10));

        // result "nutrition label"
        resultBox = new LinearLayout(this);
        resultBox.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable border = round(Color.WHITE, 6);
        border.setStroke(dp(3), INK);
        resultBox.setBackground(border);
        resultBox.setPadding(dp(16), dp(14), dp(16), dp(14));
        resultBox.setVisibility(View.GONE);

        TextView lab = text(24, INK, true);
        lab.setText("Ozuqa qiymati");
        resultBox.addView(lab);
        totalView = text(40, RED, true);
        resultBox.addView(totalView, lp(4));
        macroView = text(15, INK, true);
        resultBox.addView(macroView, lp(4));
        itemsView = text(15, INK, false);
        itemsView.setLineSpacing(0, 1.25f);
        resultBox.addView(itemsView, lp(10));
        tipView = text(14, MUTED, false);
        resultBox.addView(tipView, lp(8));
        addBtn = button("Bugungi ro'yxatga qo'shish", GREEN, Color.WHITE);
        addBtn.setOnClickListener(v -> addToday());
        resultBox.addView(addBtn, lp(12));
        root.addView(resultBox, lp(18));

        // daily norm panel
        LinearLayout normBox = new LinearLayout(this);
        normBox.setOrientation(LinearLayout.VERTICAL);
        normBox.setBackground(round(Color.WHITE, 18));
        normBox.setPadding(dp(16), dp(14), dp(16), dp(14));
        normView = text(15, MUTED, false);
        normBox.addView(normView);
        dayView = text(26, INK, true);
        normBox.addView(dayView, lp(4));
        dayBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        dayBar.setMax(100);
        normBox.addView(dayBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(14)) {{ topMargin = dp(8); }});
        statusView = text(16, GREEN, true);
        normBox.addView(statusView, lp(8));
        planView = text(14, MUTED, false);
        planView.setLineSpacing(0, 1.2f);
        normBox.addView(planView, lp(8));
        Button editProfile = button("👤 Ma'lumotlarimni o'zgartirish", BG, INK);
        editProfile.setOnClickListener(v -> askProfile());
        normBox.addView(editProfile, lp(10));
        root.addView(normBox, lp(24));

        TextView logTitle = text(18, INK, true);
        logTitle.setText("Bugun yeganlarim");
        root.addView(logTitle, lp(18));
        logView = text(15, INK, false);
        logView.setLineSpacing(0, 1.3f);
        root.addView(logView, lp(6));
        Button clear = button("Bugungi ro'yxatni tozalash", Color.WHITE, MUTED);
        clear.setOnClickListener(v -> {
            prefs.edit().remove("log_" + today()).apply();
            renderDay();
        });
        root.addView(clear, lp(10));

        TextView note = text(13, MUTED, false);
        note.setText("Natija rasm asosidagi taxmin. Aniq hisob uchun tarozida tortib ko'ring.");
        root.addView(note, lp(14));

        setContentView(scroll);
    }

    // ---------- API key ----------
    private void askKey() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText key = new EditText(this);
        key.setHint("Gemini API kaliti");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        key.setText(prefs.getString("key", ""));
        EditText model = new EditText(this);
        model.setHint("Model nomi");
        model.setText(prefs.getString("model", DEFAULT_MODEL));
        TextView info = text(13, MUTED, false);
        info.setText("Kalitni aistudio.google.com/apikey saytidan bepul oling. Model nomini odatda o'zgartirmang.");
        box.addView(key);
        box.addView(model);
        box.addView(info);
        new AlertDialog.Builder(this)
            .setTitle("Sozlamalar")
            .setView(box)
            .setPositiveButton("Saqlash", (d, w) -> {
                String m = model.getText().toString().trim();
                prefs.edit()
                    .putString("key", key.getText().toString().trim())
                    .putString("model", m.isEmpty() ? DEFAULT_MODEL : m)
                    .apply();
                if (prefs.getInt("weight", 0) == 0) askProfile();
            })
            .setNegativeButton("Bekor", null)
            .show();
    }

    // ---------- camera / gallery ----------
    private void openCamera() {
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, "ovqat_" + System.currentTimeMillis() + ".jpg");
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Kaloriya");
            cameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(i, REQ_CAMERA);
        } catch (Exception e) {
            toast("Kamerani ochib bo'lmadi: " + e.getMessage());
        }
    }

    private void openGallery() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        startActivityForResult(Intent.createChooser(i, "Rasm tanlang"), REQ_GALLERY);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK) {
            if (req == REQ_CAMERA && cameraUri != null) {
                try { getContentResolver().delete(cameraUri, null, null); } catch (Exception ignored) {}
            }
            return;
        }
        Uri uri = req == REQ_CAMERA ? cameraUri : (data != null ? data.getData() : null);
        if (uri == null) return;
        try {
            photo = loadScaled(uri, 1280);
            preview.setImageBitmap(photo);
            hint.setText("Rasm tayyor. Endi hisoblang.");
            analyzeBtn.setEnabled(true);
            analyzeBtn.setAlpha(1f);
            resultBox.setVisibility(View.GONE);
        } catch (Exception e) {
            toast("Rasmni ochib bo'lmadi");
        }
    }

    private Bitmap loadScaled(Uri uri, int max) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        Bitmap b;
        try (InputStream in = getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o2); }
        if (b == null) throw new Exception("decode");
        int rot = 0;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (ori == ExifInterface.ORIENTATION_ROTATE_90) rot = 90;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_180) rot = 180;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_270) rot = 270;
        } catch (Exception ignored) {}
        float k = Math.min(1f, (float) max / Math.max(b.getWidth(), b.getHeight()));
        Matrix m = new Matrix();
        m.postScale(k, k);
        m.postRotate(rot);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    // ---------- analysis ----------
    private void analyze() {
        String key = prefs.getString("key", "");
        if (key.isEmpty()) { askKey(); return; }
        if (photo == null) return;
        analyzeBtn.setEnabled(false);
        analyzeBtn.setAlpha(0.4f);
        progress.setVisibility(View.VISIBLE);
        hint.setText("Hisoblanmoqda…");
        final String model = prefs.getString("model", DEFAULT_MODEL);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        photo.compress(Bitmap.CompressFormat.JPEG, 85, bos);
        final String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);

        new Thread(() -> {
            String err = null;
            JSONObject result = null;
            try {
                result = callGemini(key, model, b64);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final JSONObject r = result;
            final String er = err;
            ui.post(() -> {
                progress.setVisibility(View.GONE);
                analyzeBtn.setEnabled(true);
                analyzeBtn.setAlpha(1f);
                if (er != null) { hint.setText("Xatolik: " + er); return; }
                show(r);
            });
        }).start();
    }

    private JSONObject callGemini(String key, String model, String b64) throws Exception {
        JSONObject img = new JSONObject().put("inline_data",
            new JSONObject().put("mime_type", "image/jpeg").put("data", b64));
        JSONObject txt = new JSONObject().put("text", PROMPT);
        JSONObject body = new JSONObject()
            .put("contents", new JSONArray().put(new JSONObject().put("parts", new JSONArray().put(img).put(txt))))
            .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));

        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(90000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("x-goog-api-key", key);
        try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }

        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        String resp = readAll(in);
        if (code >= 400) {
            String msg = "server " + code;
            try { msg = new JSONObject(resp).getJSONObject("error").getString("message"); } catch (Exception ignored) {}
            if (code == 400 || code == 403) msg = "Kalit yoki model nomi noto'g'ri (⚙ bosing). " + msg;
            if (code == 404) msg = "Model topilmadi — ⚙ ichida model nomini tekshiring. " + msg;
            if (code == 429) msg = "So'rovlar limiti tugadi, birozdan keyin urinib ko'ring.";
            throw new Exception(msg);
        }
        JSONArray parts = new JSONObject(resp).getJSONArray("candidates")
            .getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.getJSONObject(i);
            if (p.optBoolean("thought", false)) continue;
            sb.append(p.optString("text", ""));
        }
        String s = sb.toString().trim();
        int a = s.indexOf('{'), b = s.lastIndexOf('}');
        if (a < 0 || b < a) throw new Exception("Javobni tushunib bo'lmadi");
        return new JSONObject(s.substring(a, b + 1));
    }

    private String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    private void show(JSONObject r) {
        JSONArray items = r.optJSONArray("items");
        if (!r.optBoolean("food", true) || items == null || items.length() == 0) {
            hint.setText(r.optString("tip", "Rasmda ovqat topilmadi."));
            resultBox.setVisibility(View.GONE);
            return;
        }
        lastItems = items;
        int kcal = 0, pr = 0, fat = 0, carb = 0;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            int k = it.optInt("kcal"), p = it.optInt("protein"), f = it.optInt("fat"), cb = it.optInt("carbs");
            kcal += k; pr += p; fat += f; carb += cb;
            sb.append("• ").append(it.optString("name", "Taom"))
              .append(" (~").append(it.optInt("grams")).append(" g) — ").append(k).append(" kkal\n");
        }
        totalView.setText(kcal + " kkal");
        macroView.setText("Oqsil " + pr + " g   ·   Yog' " + fat + " g   ·   Uglevod " + carb + " g");
        itemsView.setText(sb.toString().trim());
        tipView.setText(r.optString("tip", ""));
        addBtn.setEnabled(true);
        addBtn.setText("Bugungi ro'yxatga qo'shish");
        resultBox.setVisibility(View.VISIBLE);
        hint.setText("Tayyor!");
    }

    // ---------- daily log ----------
    private String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()); }

    private void addToday() {
        if (lastItems == null) return;
        try {
            JSONArray log = new JSONArray(prefs.getString("log_" + today(), "[]"));
            int kcal = 0;
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < lastItems.length(); i++) {
                JSONObject it = lastItems.optJSONObject(i);
                if (it == null) continue;
                kcal += it.optInt("kcal");
                if (names.length() > 0) names.append(", ");
                names.append(it.optString("name"));
            }
            log.put(new JSONObject()
                .put("name", names.toString())
                .put("kcal", kcal)
                .put("time", new SimpleDateFormat("HH:mm", Locale.US).format(new Date())));
            prefs.edit().putString("log_" + today(), log.toString()).apply();
            addBtn.setEnabled(false);
            addBtn.setText("Qo'shildi ✓");
            renderDay();
        } catch (Exception e) {
            toast("Saqlab bo'lmadi");
        }
    }

    private void renderDay() {
        try {
            JSONArray log = new JSONArray(prefs.getString("log_" + today(), "[]"));
            int total = 0;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < log.length(); i++) {
                JSONObject o = log.getJSONObject(i);
                total += o.optInt("kcal");
                sb.append(o.optString("time")).append("  ").append(o.optString("name"))
                  .append(" — ").append(o.optInt("kcal")).append(" kkal\n");
            }
            logView.setText(log.length() == 0 ? "Bugun hali hech narsa qo'shilmagan." : sb.toString().trim());
            renderNorm(total);
        } catch (Exception e) {
            renderNorm(0);
        }
    }

    // ---------- profile & daily norm ----------
    private static final String[] ACT_NAMES = {
        "Kam harakat (o'tirib ishlash)",
        "Yengil (haftada 1–3 marta sport)",
        "O'rtacha (haftada 3–5 marta sport)",
        "Faol (har kuni sport / og'ir ish)"
    };
    private static final double[] ACT_K = {1.2, 1.375, 1.55, 1.725};

    /** returns {norm, tdee} or null if profile is empty */
    private int[] computeNorm() {
        int age = prefs.getInt("age", 0), w = prefs.getInt("weight", 0), h = prefs.getInt("height", 0);
        if (age == 0 || w == 0 || h == 0) return null;
        boolean male = prefs.getBoolean("male", true);
        int act = Math.max(0, Math.min(3, prefs.getInt("act", 0)));
        double bmr = 10 * w + 6.25 * h - 5 * age + (male ? 5 : -161);
        int tdee = (int) Math.round(bmr * ACT_K[act]);
        int norm = tdee;
        if (prefs.getInt("loss", 0) > 0) {
            norm = Math.max(tdee - 500, male ? 1500 : 1200);
            if (norm > tdee) norm = tdee;
        }
        return new int[]{norm, tdee};
    }

    private void renderNorm(int eaten) {
        int[] n = computeNorm();
        if (n == null) {
            normView.setText("Kunlik me'yor hali hisoblanmagan");
            dayView.setText("Bugun: " + eaten + " kkal");
            dayBar.setProgress(0);
            statusView.setText("👤 tugmasini bosib yosh, vazn va bo'yingizni kiriting.");
            statusView.setTextColor(MUTED);
            planView.setText("");
            return;
        }
        int norm = n[0], tdee = n[1];
        int w = prefs.getInt("weight", 0), loss = prefs.getInt("loss", 0);
        normView.setText("Kunlik me'yoringiz: " + norm + " kkal");
        dayView.setText(eaten + " / " + norm + " kkal");
        dayBar.setProgress(Math.min(100, Math.round(eaten * 100f / norm)));
        if (eaten <= norm) {
            statusView.setTextColor(GREEN);
            statusView.setText("✅ Yana " + (norm - eaten) + " kkal yeyishingiz mumkin");
        } else {
            int over = eaten - norm;
            double perMin = 3.5 * 3.5 * w / 200.0;   // piyoda tez yurish, kkal/daqiqa
            int walk = (int) Math.ceil(over / Math.max(1, perMin));
            statusView.setTextColor(RED);
            statusView.setText("⚠️ Me'yordan " + over + " kkal oshib ketdi.\n" +
                "Shuni yo'qotish uchun ~" + walk + " daqiqa tez piyoda yuring.");
        }
        StringBuilder p = new StringBuilder();
        p.append("Vazningizni ushlab turish uchun: ").append(tdee).append(" kkal/kun.");
        if (loss > 0) {
            int deficit = Math.max(1, tdee - norm);
            int weeks = (int) Math.ceil(loss * 7700.0 / deficit / 7.0);
            p.append("\nMaqsad: ").append(loss).append(" kg tashlash → ")
             .append(w).append(" kg dan ").append(w - loss).append(" kg gacha.")
             .append("\nHar kuni me'yorda yesangiz, taxminan ").append(weeks)
             .append(" haftada (~").append(Math.round(weeks / 4.3f)).append(" oy) erishasiz.")
             .append("\nHaftasiga ~0.5 kg tashlash — xavfsiz sur'at.");
        }
        planView.setText(p.toString());
    }

    private EditText numField(String hint, int value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        if (value > 0) e.setText(String.valueOf(value));
        return e;
    }

    private void askProfile() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        android.widget.RadioGroup sex = new android.widget.RadioGroup(this);
        sex.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.RadioButton m = new android.widget.RadioButton(this);
        m.setText("Erkak"); m.setId(View.generateViewId());
        android.widget.RadioButton f = new android.widget.RadioButton(this);
        f.setText("Ayol"); f.setId(View.generateViewId());
        sex.addView(m); sex.addView(f);
        sex.check(prefs.getBoolean("male", true) ? m.getId() : f.getId());
        box.addView(sex);

        EditText age = numField("Yosh (yil)", prefs.getInt("age", 0));
        EditText weight = numField("Vazn (kg)", prefs.getInt("weight", 0));
        EditText height = numField("Bo'y (sm), masalan 174", prefs.getInt("height", 0));
        EditText loss = numField("Necha kg tashlamoqchisiz (0 — kerak emas)", prefs.getInt("loss", 0));
        box.addView(age); box.addView(weight); box.addView(height); box.addView(loss);

        TextView al = text(14, MUTED, false);
        al.setText("Harakat darajasi:");
        box.addView(al, lp(8));
        android.widget.Spinner act = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<>(
            this, android.R.layout.simple_spinner_dropdown_item, ACT_NAMES);
        act.setAdapter(ad);
        act.setSelection(Math.max(0, Math.min(3, prefs.getInt("act", 0))));
        box.addView(act);

        ScrollView sv = new ScrollView(this);
        sv.addView(box);

        new AlertDialog.Builder(this)
            .setTitle("Ma'lumotlarim")
            .setView(sv)
            .setPositiveButton("Saqlash", (d, w) -> {
                int a = parse(age), wt = parse(weight), ht = parse(height), ls = parse(loss);
                if (a < 10 || a > 100 || wt < 30 || wt > 300 || ht < 100 || ht > 230) {
                    toast("Yosh, vazn yoki bo'y noto'g'ri kiritildi");
                    return;
                }
                if (ls < 0 || ls >= wt - 30) ls = 0;
                prefs.edit()
                    .putBoolean("male", sex.getCheckedRadioButtonId() == m.getId())
                    .putInt("age", a).putInt("weight", wt).putInt("height", ht)
                    .putInt("loss", ls).putInt("act", act.getSelectedItemPosition())
                    .apply();
                renderDay();
            })
            .setNegativeButton("Bekor", null)
            .show();
    }

    private int parse(EditText e) {
        try { return Integer.parseInt(e.getText().toString().trim()); } catch (Exception ex) { return 0; }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
