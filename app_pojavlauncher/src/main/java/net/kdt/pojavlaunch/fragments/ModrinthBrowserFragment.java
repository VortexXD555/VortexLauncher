package net.kdt.pojavlaunch.fragments;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.drawable.RoundedBitmapDrawable;
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.modloaders.modpacks.api.ModrinthApi;
import net.kdt.pojavlaunch.modloaders.modpacks.imagecache.ImageReceiver;
import net.kdt.pojavlaunch.modloaders.modpacks.imagecache.ModIconCache;
import net.kdt.pojavlaunch.modloaders.modpacks.models.Constants;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModDetail;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModItem;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.profiles.VersionSelectorDialog;
import net.kdt.pojavlaunch.progresskeeper.ProgressKeeper;
import net.kdt.pojavlaunch.utils.DownloadUtils;
import net.kdt.pojavlaunch.utils.FileUtils;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class ModrinthBrowserFragment extends Fragment {
    public static final String TAG = "ModrinthBrowserFragment";

    private static final String MODRINTH_API = "https://api.modrinth.com/v2";
    private static final int PAGE_LIMIT = 20;

    private static final String[] SORT_KEYS = {"downloads", "relevance", "follows", "newest", "updated"};

    private final ExecutorService mExecutor = Executors.newFixedThreadPool(3);
    private final AtomicInteger mSearchToken = new AtomicInteger(0);
    private final List<ProjectItem> mProjects = new ArrayList<>();
    private final ModIconCache mIconCache = new ModIconCache();
    private final ModrinthApi mModrinthApi = new ModrinthApi();

    private String mSelectedCategory = "mod"; // mod, shader, resourcepack, modpack, datapack, world
    private String mSelectedMcVersion = "";
    private String mSelectedSort = "downloads";
    private String mCurrentQuery = "";
    private int mOffset = 0;
    private int mTotalHits = 0;
    private boolean mIsLoading = false;
    private boolean mSuppressSortEvent = true;

    private RecyclerView mRecyclerView;
    private ProjectAdapter mAdapter;
    private EditText mSearchInput;
    private Button mVersionFilterBtn;
    private Spinner mSortSpinner;
    private View mWorldBanner;
    private View mStateContainer;
    private ProgressBar mLoadingSpinner;
    private TextView mStateText;
    private Button mRetryBtn;
    private TextView mTargetProfileText;

    private TextView mTabMods, mTabShaders, mTabPacks, mTabModpacks, mTabDatapacks, mTabWorlds;

    private final ActivityResultLauncher<String[]> mWorldZipPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    importWorldZip(uri);
                }
            });

    public ModrinthBrowserFragment() {
        super(R.layout.fragment_modrinth_browser);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        ImageButton backBtn = view.findViewById(R.id.modrinth_back_btn);
        Button webBtn = view.findViewById(R.id.modrinth_web_btn);
        ImageButton searchBtn = view.findViewById(R.id.modrinth_search_btn);
        Button importWorldBtn = view.findViewById(R.id.modrinth_import_world_btn);

        mTargetProfileText = view.findViewById(R.id.modrinth_target_profile);
        mSearchInput = view.findViewById(R.id.modrinth_search_input);
        mVersionFilterBtn = view.findViewById(R.id.modrinth_version_filter_btn);
        mSortSpinner = view.findViewById(R.id.modrinth_sort_spinner);
        mWorldBanner = view.findViewById(R.id.modrinth_world_banner);
        mRecyclerView = view.findViewById(R.id.modrinth_recycler);
        mStateContainer = view.findViewById(R.id.modrinth_state_container);
        mLoadingSpinner = view.findViewById(R.id.modrinth_loading_spinner);
        mStateText = view.findViewById(R.id.modrinth_state_text);
        mRetryBtn = view.findViewById(R.id.modrinth_retry_btn);

        mTabMods = view.findViewById(R.id.tab_mods);
        mTabShaders = view.findViewById(R.id.tab_shaders);
        mTabPacks = view.findViewById(R.id.tab_resourcepacks);
        mTabModpacks = view.findViewById(R.id.tab_modpacks);
        mTabDatapacks = view.findViewById(R.id.tab_datapacks);
        mTabWorlds = view.findViewById(R.id.tab_worlds);

        updateTargetProfileLabel();

        backBtn.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        webBtn.setOnClickListener(v -> Tools.openURL(requireActivity(), getModrinthWebUrl()));
        importWorldBtn.setOnClickListener(v -> mWorldZipPicker.launch(new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"}));

        mTabMods.setOnClickListener(v -> selectCategory("mod"));
        mTabShaders.setOnClickListener(v -> selectCategory("shader"));
        mTabPacks.setOnClickListener(v -> selectCategory("resourcepack"));
        mTabModpacks.setOnClickListener(v -> selectCategory("modpack"));
        mTabDatapacks.setOnClickListener(v -> selectCategory("datapack"));
        mTabWorlds.setOnClickListener(v -> selectCategory("world"));

        String[] sortLabels = {
                getString(R.string.modrinth_sort_downloads),
                getString(R.string.modrinth_sort_relevance),
                getString(R.string.modrinth_sort_follows),
                getString(R.string.modrinth_sort_newest),
                getString(R.string.modrinth_sort_updated)
        };
        ArrayAdapter<String> sortAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, sortLabels);
        sortAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mSortSpinner.setAdapter(sortAdapter);
        mSortSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                if (mSuppressSortEvent) {
                    mSuppressSortEvent = false;
                    return;
                }
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(0xFFFFFFFF);
                }
                mSelectedSort = SORT_KEYS[position];
                performSearch(true);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        mVersionFilterBtn.setOnClickListener(v -> showVersionFilterDialog());

        searchBtn.setOnClickListener(v -> {
            mCurrentQuery = mSearchInput.getText().toString().trim();
            mSearchInput.clearFocus();
            performSearch(true);
        });

        mSearchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                mCurrentQuery = mSearchInput.getText().toString().trim();
                mSearchInput.clearFocus();
                performSearch(true);
                return true;
            }
            return false;
        });

        mRetryBtn.setOnClickListener(v -> performSearch(true));

        mAdapter = new ProjectAdapter();
        LinearLayoutManager layoutManager = new LinearLayoutManager(getContext());
        mRecyclerView.setLayoutManager(layoutManager);
        mRecyclerView.setAdapter(mAdapter);
        mRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy <= 0 || mIsLoading) return;
                int lastVisible = layoutManager.findLastVisibleItemPosition();
                if (lastVisible >= mProjects.size() - 5 && mOffset < mTotalHits) {
                    performSearch(false);
                }
            }
        });

        updateTabStyles();
        performSearch(true);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdownNow();
    }

    private void updateTargetProfileLabel() {
        String label = "Default";
        try {
            String key = LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
            if (Tools.isValidString(key)) {
                LauncherProfiles.load();
                MinecraftProfile prof = LauncherProfiles.mainProfileJson.profiles.get(key);
                if (prof != null && Tools.isValidString(prof.name)) {
                    label = prof.name;
                }
            }
        } catch (Throwable ignored) {}
        mTargetProfileText.setText(getString(R.string.modrinth_active_profile, label));
    }

    private File getCurrentGameDirectory() {
        try {
            String key = LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
            if (Tools.isValidString(key)) {
                LauncherProfiles.load();
                MinecraftProfile prof = LauncherProfiles.mainProfileJson.profiles.get(key);
                if (prof != null) {
                    return Tools.getGameDirPath(prof);
                }
            }
        } catch (Throwable ignored) {}
        return new File(Tools.DIR_GAME_NEW);
    }

    private String getModrinthWebUrl() {
        switch (mSelectedCategory) {
            case "shader": return "https://modrinth.com/shaders";
            case "resourcepack": return "https://modrinth.com/resourcepacks";
            case "modpack": return "https://modrinth.com/modpacks";
            case "datapack":
            case "world": return "https://modrinth.com/datapacks";
            default: return "https://modrinth.com/mods";
        }
    }

    private void selectCategory(String category) {
        if (mSelectedCategory.equals(category)) return;
        mSelectedCategory = category;
        updateTabStyles();
        performSearch(true);
    }

    private void updateTabStyles() {
        mTabMods.setSelected("mod".equals(mSelectedCategory));
        mTabShaders.setSelected("shader".equals(mSelectedCategory));
        mTabPacks.setSelected("resourcepack".equals(mSelectedCategory));
        mTabModpacks.setSelected("modpack".equals(mSelectedCategory));
        mTabDatapacks.setSelected("datapack".equals(mSelectedCategory));
        mTabWorlds.setSelected("world".equals(mSelectedCategory));
        mWorldBanner.setVisibility("world".equals(mSelectedCategory) ? View.VISIBLE : View.GONE);
    }

    private void showVersionFilterDialog() {
        String[] options = {
                getString(R.string.modrinth_filter_any_version),
                "Pick Minecraft Version…"
        };
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.modrinth_filter_version)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        mSelectedMcVersion = "";
                        mVersionFilterBtn.setText(R.string.modrinth_filter_any_version);
                        performSearch(true);
                    } else {
                        VersionSelectorDialog.open(requireContext(), false, (id, snapshot) -> {
                            mSelectedMcVersion = id == null ? "" : id;
                            mVersionFilterBtn.setText(mSelectedMcVersion.isEmpty()
                                    ? getString(R.string.modrinth_filter_any_version)
                                    : "MC " + mSelectedMcVersion);
                            performSearch(true);
                        });
                    }
                })
                .show();
    }

    private void performSearch(boolean reset) {
        final int token = mSearchToken.incrementAndGet();
        mIsLoading = true;
        if (reset) {
            mOffset = 0;
            mTotalHits = 0;
            mProjects.clear();
            mAdapter.notifyDataSetChanged();
            showState(true, getString(R.string.modrinth_loading), false);
        }

        final String apiType = "world".equals(mSelectedCategory) ? "datapack" : mSelectedCategory;
        final String query = "world".equals(mSelectedCategory) && mCurrentQuery.isEmpty()
                ? "worldgen"
                : mCurrentQuery;
        final String mcVersion = mSelectedMcVersion;
        final String sort = mSelectedSort;
        final int offset = mOffset;

        mExecutor.execute(() -> {
            try {
                StringBuilder facets = new StringBuilder();
                facets.append("[[\"project_type:").append(apiType).append("\"]");
                if (mcVersion != null && !mcVersion.isEmpty()) {
                    facets.append(",[\"versions:").append(mcVersion).append("\"]");
                }
                facets.append("]");

                String url = MODRINTH_API + "/search"
                        + "?query=" + URLEncoder.encode(query, "UTF-8")
                        + "&facets=" + URLEncoder.encode(facets.toString(), "UTF-8")
                        + "&index=" + URLEncoder.encode(sort, "UTF-8")
                        + "&limit=" + PAGE_LIMIT
                        + "&offset=" + offset;

                String jsonStr = httpGet(url);
                JsonObject root = JsonParser.parseString(jsonStr).getAsJsonObject();
                int totalHits = root.has("total_hits") ? root.get("total_hits").getAsInt() : 0;
                JsonArray hits = root.getAsJsonArray("hits");
                List<ProjectItem> newItems = new ArrayList<>();
                if (hits != null) {
                    for (JsonElement el : hits) {
                        JsonObject obj = el.getAsJsonObject();
                        ProjectItem item = new ProjectItem();
                        item.projectId = getStr(obj, "project_id", "");
                        item.title = getStr(obj, "title", "Unknown");
                        item.author = getStr(obj, "author", "");
                        item.description = getStr(obj, "description", "");
                        item.iconUrl = getStr(obj, "icon_url", "");
                        item.projectType = getStr(obj, "project_type", apiType);
                        item.downloads = obj.has("downloads") && !obj.get("downloads").isJsonNull()
                                ? obj.get("downloads").getAsLong() : 0;
                        newItems.add(item);
                    }
                }

                Tools.runOnUiThread(() -> {
                    if (!isAdded() || token != mSearchToken.get()) return;
                    mIsLoading = false;
                    mTotalHits = totalHits;
                    int start = mProjects.size();
                    mProjects.addAll(newItems);
                    mOffset += newItems.size();
                    if (reset) {
                        mAdapter.notifyDataSetChanged();
                    } else if (!newItems.isEmpty()) {
                        mAdapter.notifyItemRangeInserted(start, newItems.size());
                    }
                    if (mProjects.isEmpty()) {
                        showState(false, getString(R.string.modrinth_no_results), false);
                    } else {
                        mStateContainer.setVisibility(View.GONE);
                    }
                });
            } catch (Exception e) {
                Tools.runOnUiThread(() -> {
                    if (!isAdded() || token != mSearchToken.get()) return;
                    mIsLoading = false;
                    if (mProjects.isEmpty()) {
                        showState(false, getString(R.string.modrinth_error), true);
                    } else {
                        Toast.makeText(getContext(), R.string.modrinth_error, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void showState(boolean loading, String text, boolean showRetry) {
        mStateContainer.setVisibility(View.VISIBLE);
        mLoadingSpinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        mStateText.setText(text);
        mRetryBtn.setVisibility(showRetry ? View.VISIBLE : View.GONE);
    }

    private void openProjectVersions(ProjectItem project) {
        if (!isAdded()) return;
        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_modrinth_versions, null);
        TextView titleView = dialogView.findViewById(R.id.dialog_project_title);
        TextView subtitleView = dialogView.findViewById(R.id.dialog_project_subtitle);
        ListView listView = dialogView.findViewById(R.id.dialog_versions_list);
        View stateView = dialogView.findViewById(R.id.dialog_versions_state);
        ProgressBar progressBar = dialogView.findViewById(R.id.dialog_versions_progress);
        TextView statusText = dialogView.findViewById(R.id.dialog_versions_status_text);

        titleView.setText(project.title);
        subtitleView.setText("modpack".equals(project.projectType)
                ? getString(R.string.modrinth_modpack_hint)
                : getString(R.string.modrinth_select_version));

        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setView(dialogView)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.show();

        final String mcVersion = mSelectedMcVersion;
        mExecutor.execute(() -> {
            try {
                String url = MODRINTH_API + "/project/" + URLEncoder.encode(project.projectId, "UTF-8") + "/version";
                if (mcVersion != null && !mcVersion.isEmpty()) {
                    String gVersions = "[\"" + mcVersion + "\"]";
                    url += "?game_versions=" + URLEncoder.encode(gVersions, "UTF-8");
                }
                String jsonStr = httpGet(url);
                JsonArray arr = JsonParser.parseString(jsonStr).getAsJsonArray();
                List<VersionItem> versions = new ArrayList<>();
                for (JsonElement el : arr) {
                    JsonObject obj = el.getAsJsonObject();
                    JsonArray files = obj.getAsJsonArray("files");
                    if (files == null || files.size() == 0) continue;
                    JsonObject fileObj = files.get(0).getAsJsonObject();
                    for (JsonElement fe : files) {
                        JsonObject fo = fe.getAsJsonObject();
                        if (fo.has("primary") && fo.get("primary").getAsBoolean()) {
                            fileObj = fo;
                            break;
                        }
                    }

                    VersionItem v = new VersionItem();
                    v.name = getStr(obj, "name", getStr(obj, "version_number", "Version"));
                    v.fileUrl = getStr(fileObj, "url", "");
                    v.fileName = getStr(fileObj, "filename", "file");
                    v.fileSize = fileObj.has("size") && !fileObj.get("size").isJsonNull()
                            ? fileObj.get("size").getAsLong() : 0;
                    if (fileObj.has("hashes") && fileObj.get("hashes").isJsonObject()) {
                        v.sha1 = getStr(fileObj.getAsJsonObject("hashes"), "sha1", null);
                    }
                    v.mcVersions = joinJsonArray(obj.getAsJsonArray("game_versions"), 3);
                    v.loaders = joinJsonArray(obj.getAsJsonArray("loaders"), 3);
                    if (!v.fileUrl.isEmpty()) {
                        versions.add(v);
                    }
                }

                Tools.runOnUiThread(() -> {
                    if (!isAdded() || !dialog.isShowing()) return;
                    if (versions.isEmpty()) {
                        progressBar.setVisibility(View.GONE);
                        statusText.setText(R.string.modrinth_no_versions);
                        return;
                    }
                    stateView.setVisibility(View.GONE);
                    listView.setAdapter(new VersionAdapter(requireContext(), versions));
                    listView.setOnItemClickListener((parent, itemView, position, id) -> {
                        VersionItem selected = versions.get(position);
                        dialog.dismiss();
                        handleInstallSelected(project, selected, versions, position);
                    });
                });
            } catch (Exception e) {
                Tools.runOnUiThread(() -> {
                    if (!isAdded() || !dialog.isShowing()) return;
                    progressBar.setVisibility(View.GONE);
                    statusText.setText(R.string.modrinth_error);
                });
            }
        });
    }

    private void handleInstallSelected(ProjectItem project, VersionItem selected, List<VersionItem> allVersions, int position) {
        if ("modpack".equals(project.projectType)) {
            if (ProgressKeeper.hasOngoingTasks()) {
                Toast.makeText(getContext(), R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
                return;
            }
            ModItem item = new ModItem(
                    Constants.SOURCE_MODRINTH,
                    true,
                    project.projectId,
                    project.title,
                    project.description,
                    project.iconUrl
            );
            int n = allVersions.size();
            String[] names = new String[n];
            String[] mcNames = new String[n];
            String[] urls = new String[n];
            String[] hashes = new String[n];
            for (int i = 0; i < n; i++) {
                VersionItem vi = allVersions.get(i);
                names[i] = vi.name;
                mcNames[i] = vi.mcVersions.isEmpty() ? "any" : vi.mcVersions;
                urls[i] = vi.fileUrl;
                hashes[i] = vi.sha1;
            }
            ModDetail detail = new ModDetail(item, names, mcNames, urls, hashes);
            Toast.makeText(getContext(), getString(R.string.modrinth_downloading, project.title), Toast.LENGTH_SHORT).show();
            mModrinthApi.handleInstallation(requireContext().getApplicationContext(), detail, position);
            return;
        }

        if ("datapack".equals(project.projectType)) {
            promptDatapackDestinationAndDownload(selected);
            return;
        }

        File gameDir = getCurrentGameDirectory();
        String subFolder;
        if ("shader".equals(project.projectType)) {
            subFolder = "shaderpacks";
        } else if ("resourcepack".equals(project.projectType)) {
            subFolder = "resourcepacks";
        } else {
            subFolder = "mods";
        }
        downloadToFolder(selected, new File(gameDir, subFolder), subFolder);
    }

    private void promptDatapackDestinationAndDownload(VersionItem selected) {
        File gameDir = getCurrentGameDirectory();
        File savesDir = new File(gameDir, "saves");
        List<String> labels = new ArrayList<>();
        List<File> targets = new ArrayList<>();
        labels.add(getString(R.string.modrinth_datapack_global));
        targets.add(new File(gameDir, "datapacks"));

        File[] worlds = savesDir.listFiles();
        if (worlds != null) {
            for (File w : worlds) {
                if (w.isDirectory() && new File(w, "level.dat").exists()) {
                    labels.add("World: " + w.getName());
                    targets.add(new File(w, "datapacks"));
                }
            }
        }

        if (targets.size() == 1) {
            downloadToFolder(selected, targets.get(0), "datapacks");
            return;
        }

        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.modrinth_datapack_target)
                .setItems(labels.toArray(new String[0]), (d, which) ->
                        downloadToFolder(selected, targets.get(which), labels.get(which)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void downloadToFolder(VersionItem version, File folder, String label) {
        Toast.makeText(getContext(), getString(R.string.modrinth_downloading, version.fileName), Toast.LENGTH_SHORT).show();
        mExecutor.execute(() -> {
            try {
                if (!folder.exists() && !folder.mkdirs()) {
                    throw new IOException("Cannot create folder: " + folder.getAbsolutePath());
                }
                String safeName = sanitizeFileName(version.fileName);
                File destFile = new File(folder, safeName);
                DownloadUtils.downloadFile(version.fileUrl, destFile);
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(),
                            getString(R.string.modrinth_installed_to, safeName, label),
                            Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(),
                            getString(R.string.modrinth_install_failed, e.getMessage()),
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void importWorldZip(Uri uri) {
        Toast.makeText(getContext(), "Importing world…", Toast.LENGTH_SHORT).show();
        mExecutor.execute(() -> {
            File tempRoot = new File(Tools.DIR_CACHE, "world_import_" + System.currentTimeMillis());
            try {
                String zipDisplayName = getDisplayName(uri);
                if (zipDisplayName == null || zipDisplayName.isEmpty()) {
                    zipDisplayName = "ImportedWorld_" + System.currentTimeMillis();
                }
                if (zipDisplayName.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    zipDisplayName = zipDisplayName.substring(0, zipDisplayName.length() - 4);
                }
                zipDisplayName = sanitizeFileName(zipDisplayName);

                if (!tempRoot.mkdirs()) {
                    throw new IOException("Failed to create temp directory");
                }
                String canonicalTemp = tempRoot.getCanonicalPath() + File.separator;

                try (InputStream is = requireContext().getContentResolver().openInputStream(uri);
                     ZipInputStream zis = new ZipInputStream(is)) {
                    ZipEntry entry;
                    byte[] buffer = new byte[8192];
                    while ((entry = zis.getNextEntry()) != null) {
                        File outFile = new File(tempRoot, entry.getName());
                        if (!outFile.getCanonicalPath().startsWith(canonicalTemp)) {
                            throw new IOException("Blocked unsafe zip entry: " + entry.getName());
                        }
                        if (entry.isDirectory()) {
                            if (!outFile.exists() && !outFile.mkdirs()) {
                                throw new IOException("Failed to create dir: " + outFile.getName());
                            }
                        } else {
                            FileUtils.ensureParentDirectory(outFile);
                            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                int len;
                                while ((len = zis.read(buffer)) != -1) {
                                    fos.write(buffer, 0, len);
                                }
                            }
                        }
                        zis.closeEntry();
                    }
                }

                // Locate level.dat either at root or inside a single top-level folder
                File worldSource = tempRoot;
                if (!new File(tempRoot, "level.dat").exists()) {
                    File[] children = tempRoot.listFiles();
                    if (children != null) {
                        for (File c : children) {
                            if (c.isDirectory() && new File(c, "level.dat").exists()) {
                                worldSource = c;
                                zipDisplayName = sanitizeFileName(c.getName());
                                break;
                            }
                        }
                    }
                }
                if (!new File(worldSource, "level.dat").exists()) {
                    throw new IOException("No level.dat found in zip");
                }

                File savesDir = new File(getCurrentGameDirectory(), "saves");
                if (!savesDir.exists() && !savesDir.mkdirs()) {
                    throw new IOException("Cannot create saves directory");
                }
                File targetWorldDir = new File(savesDir, zipDisplayName);
                int suffix = 1;
                while (targetWorldDir.exists()) {
                    targetWorldDir = new File(savesDir, zipDisplayName + "_" + suffix++);
                }
                if (!worldSource.renameTo(targetWorldDir)) {
                    org.apache.commons.io.FileUtils.copyDirectory(worldSource, targetWorldDir);
                }

                final String finalName = targetWorldDir.getName();
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(),
                            getString(R.string.modrinth_world_imported, finalName),
                            Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                Tools.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    Toast.makeText(getContext(),
                            getString(R.string.modrinth_world_import_failed, e.getMessage()),
                            Toast.LENGTH_LONG).show();
                });
            } finally {
                try {
                    org.apache.commons.io.FileUtils.deleteDirectory(tempRoot);
                } catch (Exception ignored) {}
            }
        });
    }

    private String getDisplayName(Uri uri) {
        try (Cursor cursor = requireContext().getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return cursor.getString(idx);
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String httpGet(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "VortexLauncher/1.0 (Minecraft Java Android)");
        conn.setRequestProperty("Accept", "application/json");
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(12000);
        int code = conn.getResponseCode();
        if (code != HttpURLConnection.HTTP_OK) {
            throw new IOException("HTTP " + code);
        }
        try (InputStream is = conn.getInputStream()) {
            return Tools.read(is);
        } finally {
            conn.disconnect();
        }
    }

    private static String getStr(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        return obj.get(key).getAsString();
    }

    private static String joinJsonArray(JsonArray arr, int maxItems) {
        if (arr == null || arr.size() == 0) return "";
        StringBuilder sb = new StringBuilder();
        int count = Math.min(arr.size(), maxItems);
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append(", ");
            sb.append(arr.get(i).getAsString());
        }
        if (arr.size() > maxItems) sb.append("…");
        return sb.toString();
    }

    private static String formatCount(long count) {
        if (count >= 1_000_000L) return String.format(Locale.US, "%.1fM", count / 1_000_000.0);
        if (count >= 1_000L) return String.format(Locale.US, "%.1fK", count / 1_000.0);
        return String.valueOf(count);
    }

    private static String formatSize(long bytes) {
        if (bytes >= 1024 * 1024) return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        if (bytes >= 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return bytes + " B";
    }

    private static String sanitizeFileName(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
    }

    private static class ProjectItem {
        String projectId;
        String title;
        String author;
        String description;
        String iconUrl;
        String projectType;
        long downloads;
    }

    private static class VersionItem {
        String name;
        String fileUrl;
        String fileName;
        String sha1;
        long fileSize;
        String mcVersions;
        String loaders;
    }

    private class ProjectAdapter extends RecyclerView.Adapter<ProjectAdapter.VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_modrinth_project, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            ProjectItem item = mProjects.get(position);
            holder.bind(item);
        }

        @Override
        public int getItemCount() {
            return mProjects.size();
        }

        class VH extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView title, badge, meta, desc;
            ImageReceiver receiver;

            VH(@NonNull View v) {
                super(v);
                icon = v.findViewById(R.id.project_icon);
                title = v.findViewById(R.id.project_title);
                badge = v.findViewById(R.id.project_type_badge);
                meta = v.findViewById(R.id.project_meta);
                desc = v.findViewById(R.id.project_desc);
            }

            void bind(ProjectItem item) {
                title.setText(item.title);
                badge.setText(item.projectType.toUpperCase(Locale.ROOT));
                String metaText = formatCount(item.downloads) + " downloads";
                if (!item.author.isEmpty()) metaText = "by " + item.author + "  •  " + metaText;
                meta.setText(metaText);
                desc.setText(item.description);

                if (receiver != null) {
                    mIconCache.cancelImage(receiver);
                    receiver = null;
                }
                icon.setImageResource(R.drawable.ic_modrinth);
                if (item.iconUrl != null && !item.iconUrl.isEmpty()) {
                    String tag = Constants.SOURCE_MODRINTH + "_" + item.projectId;
                    receiver = bm -> {
                        if (bm == null) return;
                        RoundedBitmapDrawable rd = RoundedBitmapDrawableFactory.create(icon.getResources(), bm);
                        rd.setCornerRadius(12f);
                        icon.setImageDrawable(rd);
                    };
                    mIconCache.getImage(receiver, tag, item.iconUrl);
                }

                itemView.setOnClickListener(v -> openProjectVersions(item));
            }
        }
    }

    private static class VersionAdapter extends ArrayAdapter<VersionItem> {
        VersionAdapter(@NonNull Context context, @NonNull List<VersionItem> items) {
            super(context, 0, items);
        }

        @NonNull
        @Override
        public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(getContext()).inflate(R.layout.item_modrinth_version, parent, false);
            }
            VersionItem v = getItem(position);
            TextView name = convertView.findViewById(R.id.ver_name);
            TextView meta = convertView.findViewById(R.id.ver_meta);
            if (v != null) {
                name.setText(v.name);
                StringBuilder sb = new StringBuilder();
                if (!v.mcVersions.isEmpty()) sb.append("MC ").append(v.mcVersions);
                if (!v.loaders.isEmpty()) {
                    if (sb.length() > 0) sb.append(" • ");
                    sb.append(v.loaders);
                }
                if (v.fileSize > 0) {
                    if (sb.length() > 0) sb.append(" • ");
                    sb.append(formatSize(v.fileSize));
                }
                meta.setText(sb.toString());
            }
            return convertView;
        }
    }
}
