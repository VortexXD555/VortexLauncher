package net.kdt.pojavlaunch.fragments;

import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class SkinBrowserFragment extends Fragment {
    public static final String TAG = "SkinBrowserFragment";

    private static final String MINECRAFT_EDIT_SKIN_URL = "https://www.minecraft.net/msaprofile/mygames/editskin";
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{3,16}$");

    private static final String[] FEATURED_SKINS = {
            "Technoblade", "Dream", "Steve", "Alex",
            "Grian", "MumboJumbo", "Notch", "Sapnap",
            "DanTDM", "GeorgeNotFound", "TommyInnit", "Philza",
            "CaptainSparklez", "Herobrine", "BadBoyHalo", "Skeppy"
    };

    private final ExecutorService mExecutor = Executors.newFixedThreadPool(4);
    private final LruCache<String, Bitmap> mBitmapCache = new LruCache<>(32);
    private final List<SkinEntry> mItems = new ArrayList<>();

    private boolean mShowSavedTab = false;
    private TextView mTabBrowse, mTabSaved, mEmptyText;
    private View mSearchContainer;
    private EditText mSearchInput;
    private RecyclerView mRecyclerView;
    private SkinAdapter mAdapter;

    private final ActivityResultLauncher<String[]> mImportSkinLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    importSkinPng(uri);
                }
            });

    public SkinBrowserFragment() {
        super(R.layout.fragment_skin_browser);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        ImageButton backBtn = view.findViewById(R.id.skin_back_btn);
        Button importBtn = view.findViewById(R.id.skin_import_btn);
        ImageButton searchBtn = view.findViewById(R.id.skin_search_btn);

        mTabBrowse = view.findViewById(R.id.skin_tab_browse);
        mTabSaved = view.findViewById(R.id.skin_tab_saved);
        mSearchContainer = view.findViewById(R.id.skin_search_bar_container);
        mSearchInput = view.findViewById(R.id.skin_search_input);
        mRecyclerView = view.findViewById(R.id.skin_recycler);
        mEmptyText = view.findViewById(R.id.skin_empty_text);

        backBtn.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        importBtn.setOnClickListener(v -> mImportSkinLauncher.launch(new String[]{"image/png"}));

        mTabBrowse.setOnClickListener(v -> {
            mShowSavedTab = false;
            refreshTab();
        });
        mTabSaved.setOnClickListener(v -> {
            mShowSavedTab = true;
            refreshTab();
        });

        searchBtn.setOnClickListener(v -> searchUsername());
        mSearchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                searchUsername();
                return true;
            }
            return false;
        });

        mAdapter = new SkinAdapter();
        mRecyclerView.setLayoutManager(new GridLayoutManager(getContext(), 2));
        mRecyclerView.setAdapter(mAdapter);

        refreshTab();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdownNow();
        mBitmapCache.evictAll();
    }

    private void refreshTab() {
        mTabBrowse.setSelected(!mShowSavedTab);
        mTabSaved.setSelected(mShowSavedTab);
        mSearchContainer.setVisibility(mShowSavedTab ? View.GONE : View.VISIBLE);

        mItems.clear();
        if (!mShowSavedTab) {
            for (String name : FEATURED_SKINS) {
                mItems.add(SkinEntry.remote(name));
            }
            mEmptyText.setVisibility(View.GONE);
        } else {
            File skinsDir = getSkinsDir();
            File[] files = skinsDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && f.getName().toLowerCase(Locale.ROOT).endsWith(".png")) {
                        mItems.add(SkinEntry.local(f));
                    }
                }
            }
            mEmptyText.setVisibility(mItems.isEmpty() ? View.VISIBLE : View.GONE);
        }
        mAdapter.notifyDataSetChanged();
    }

    private void searchUsername() {
        String name = mSearchInput.getText().toString().trim();
        if (!USERNAME_PATTERN.matcher(name).matches()) {
            Toast.makeText(getContext(), R.string.skin_invalid_username, Toast.LENGTH_SHORT).show();
            return;
        }
        mSearchInput.clearFocus();
        openPreviewDialog(SkinEntry.remote(name));
    }

    private File getSkinsDir() {
        File gameDir = new File(Tools.DIR_GAME_NEW);
        try {
            String key = LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
            if (Tools.isValidString(key)) {
                LauncherProfiles.load();
                MinecraftProfile prof = LauncherProfiles.mainProfileJson.profiles.get(key);
                if (prof != null) gameDir = Tools.getGameDirPath(prof);
            }
        } catch (Throwable ignored) {}
        File skinsDir = new File(gameDir, "skins");
        if (!skinsDir.exists()) skinsDir.mkdirs();
        return skinsDir;
    }

    private void openPreviewDialog(SkinEntry entry) {
        if (!isAdded()) return;
        View dv = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_skin_preview, null);
        TextView nameView = dv.findViewById(R.id.skin_preview_name);
        ImageView bodyView = dv.findViewById(R.id.skin_preview_body);
        ProgressBar loading = dv.findViewById(R.id.skin_preview_loading);
        Button saveBtn = dv.findViewById(R.id.skin_preview_save_btn);
        Button galleryBtn = dv.findViewById(R.id.skin_preview_gallery_btn);
        Button webBtn = dv.findViewById(R.id.skin_preview_web_btn);
        Button deleteBtn = dv.findViewById(R.id.skin_preview_delete_btn);

        nameView.setText(entry.displayName);
        if (entry.localFile != null) {
            saveBtn.setVisibility(View.GONE);
            deleteBtn.setVisibility(View.VISIBLE);
        }

        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setView(dv)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.show();

        // Load body preview (remote) or decoded PNG (local)
        mExecutor.execute(() -> {
            Bitmap bmp = null;
            if (entry.localFile != null) {
                bmp = BitmapFactory.decodeFile(entry.localFile.getAbsolutePath());
            } else {
                bmp = fetchBitmap("https://mc-heads.net/body/" + entry.displayName + "/right");
            }
            final Bitmap finalBmp = bmp;
            Tools.runOnUiThread(() -> {
                if (!isAdded() || !dialog.isShowing()) return;
                loading.setVisibility(View.GONE);
                if (finalBmp != null) {
                    bodyView.setImageBitmap(finalBmp);
                    if (entry.localFile != null) {
                        bodyView.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    }
                } else {
                    Toast.makeText(getContext(), getString(R.string.skin_load_failed, entry.displayName), Toast.LENGTH_SHORT).show();
                }
            });
        });

        saveBtn.setOnClickListener(v -> downloadSkinToFolder(entry.displayName));
        galleryBtn.setOnClickListener(v -> saveSkinToGallery(entry));
        webBtn.setOnClickListener(v -> Tools.openURL(requireActivity(), MINECRAFT_EDIT_SKIN_URL));
        deleteBtn.setOnClickListener(v -> {
            if (entry.localFile == null) return;
            new AlertDialog.Builder(requireContext())
                    .setMessage(getString(R.string.skin_delete_confirm, entry.displayName))
                    .setPositiveButton(R.string.global_delete, (d, w) -> {
                        if (entry.localFile.delete()) {
                            Toast.makeText(getContext(), getString(R.string.skin_deleted, entry.displayName), Toast.LENGTH_SHORT).show();
                        }
                        dialog.dismiss();
                        refreshTab();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
    }

    private void downloadSkinToFolder(String username) {
        mExecutor.execute(() -> {
            try {
                byte[] bytes = fetchBytes("https://mc-heads.net/skin/" + username);
                Bitmap check = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (check == null) throw new IOException("Invalid skin image");
                check.recycle();

                File out = new File(getSkinsDir(), sanitize(username) + ".png");
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(bytes);
                }
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(), getString(R.string.skin_saved_to, "skins/" + out.getName()), Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(), getString(R.string.skin_save_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void saveSkinToGallery(SkinEntry entry) {
        mExecutor.execute(() -> {
            try {
                byte[] bytes;
                if (entry.localFile != null) {
                    bytes = readFileBytes(entry.localFile);
                } else {
                    bytes = fetchBytes("https://mc-heads.net/skin/" + entry.displayName);
                }
                String fileName = sanitize(entry.displayName) + ".png";
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/VortexLauncher");
                    Uri uri = requireContext().getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) throw new IOException("MediaStore insert failed");
                    try (OutputStream os = requireContext().getContentResolver().openOutputStream(uri)) {
                        if (os == null) throw new IOException("Failed to open output stream");
                        os.write(bytes);
                    }
                } else {
                    File pics = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "VortexLauncher");
                    if (!pics.exists() && !pics.mkdirs()) throw new IOException("Cannot create Pictures/VortexLauncher");
                    File out = new File(pics, fileName);
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        fos.write(bytes);
                    }
                }
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(), R.string.skin_saved_gallery, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(), getString(R.string.skin_save_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void importSkinPng(Uri uri) {
        mExecutor.execute(() -> {
            try {
                byte[] bytes;
                try (InputStream is = requireContext().getContentResolver().openInputStream(uri)) {
                    if (is == null) throw new IOException("Cannot open selected PNG");
                    bytes = readStreamBytes(is);
                }
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bmp == null) throw new IOException("Selected file is not a valid PNG image");
                bmp.recycle();

                String name = getDisplayName(uri);
                if (name == null || name.isEmpty()) name = "custom_skin_" + System.currentTimeMillis() + ".png";
                if (!name.toLowerCase(Locale.ROOT).endsWith(".png")) name += ".png";
                File out = new File(getSkinsDir(), sanitize(name));
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(bytes);
                }
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(), getString(R.string.skin_saved_to, "skins/" + out.getName()), Toast.LENGTH_LONG).show();
                    mShowSavedTab = true;
                    refreshTab();
                });
            } catch (Exception e) {
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(), getString(R.string.skin_save_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private String getDisplayName(Uri uri) {
        try (Cursor c = requireContext().getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private Bitmap fetchBitmap(String urlStr) {
        try {
            byte[] bytes = fetchBytes(urlStr);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] fetchBytes(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestProperty("User-Agent", "VortexLauncher/1.0");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        int code = conn.getResponseCode();
        if (code != HttpURLConnection.HTTP_OK) {
            throw new IOException("HTTP " + code);
        }
        try (InputStream is = conn.getInputStream()) {
            return readStreamBytes(is);
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readFileBytes(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file)) {
            return readStreamBytes(fis);
        }
    }

    private static byte[] readStreamBytes(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String sanitize(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
    }

    private static class SkinEntry {
        final String displayName;
        final File localFile;

        private SkinEntry(String displayName, File localFile) {
            this.displayName = displayName;
            this.localFile = localFile;
        }

        static SkinEntry remote(String username) {
            return new SkinEntry(username, null);
        }

        static SkinEntry local(File file) {
            String n = file.getName();
            if (n.toLowerCase(Locale.ROOT).endsWith(".png")) n = n.substring(0, n.length() - 4);
            return new SkinEntry(n, file);
        }
    }

    private class SkinAdapter extends RecyclerView.Adapter<SkinAdapter.VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_skin_card, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            holder.bind(mItems.get(position));
        }

        @Override
        public int getItemCount() {
            return mItems.size();
        }

        class VH extends RecyclerView.ViewHolder {
            final ImageView img;
            final TextView name, sub;
            String boundKey;

            VH(@NonNull View v) {
                super(v);
                img = v.findViewById(R.id.skin_card_image);
                name = v.findViewById(R.id.skin_card_name);
                sub = v.findViewById(R.id.skin_card_sub);
            }

            void bind(SkinEntry entry) {
                name.setText(entry.displayName);
                sub.setText(entry.localFile != null ? "Saved PNG" : "Tap to preview");
                final String key = entry.localFile != null
                        ? "local_" + entry.localFile.getAbsolutePath()
                        : "body_" + entry.displayName;
                boundKey = key;

                Bitmap cached = mBitmapCache.get(key);
                if (cached != null) {
                    img.setImageBitmap(cached);
                } else {
                    img.setImageResource(R.drawable.ic_vortex_skin);
                    mExecutor.execute(() -> {
                        Bitmap bmp = entry.localFile != null
                                ? BitmapFactory.decodeFile(entry.localFile.getAbsolutePath())
                                : fetchBitmap("https://mc-heads.net/body/" + entry.displayName + "/right");
                        if (bmp != null) {
                            mBitmapCache.put(key, bmp);
                            Tools.runOnUiThread(() -> {
                                if (isAdded() && key.equals(boundKey)) {
                                    img.setImageBitmap(bmp);
                                }
                            });
                        }
                    });
                }

                itemView.setOnClickListener(v -> openPreviewDialog(entry));
            }
        }
    }
}
