package com.skyler.repofetch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SettingsActivity extends Activity {

    private static final int REQ_DIR = 201;

    private ScrollView svSettings;
    private LinearLayout llMirrors;
    private TextView tvTestResult, tvDownloadDir, tvTokenStatus;
    private EditText etName, etPrefix, etHost, etPort, etToken;
    private CheckBox cbProxy;
    private RadioGroup rgTheme;
    private RadioButton rbSystem, rbDark, rbLight;
    private Button btnTestAll, btnSaveToken, btnClearToken;

    private final List<MirrorStore.Mirror> mirrors = new ArrayList<MirrorStore.Mirror>();
    private final List<View> rows = new ArrayList<View>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService tokenPool = Executors.newSingleThreadExecutor();
    private boolean testing;
    private boolean themeReady;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ThemeUtil.apply(this);
        setContentView(R.layout.activity_settings);

        svSettings = findViewById(R.id.sv_settings);
        llMirrors = findViewById(R.id.ll_mirrors);
        tvTestResult = findViewById(R.id.tv_test_result);
        tvDownloadDir = findViewById(R.id.tv_download_dir);
        etName = findViewById(R.id.et_name);
        etPrefix = findViewById(R.id.et_prefix);
        etHost = findViewById(R.id.et_host);
        etPort = findViewById(R.id.et_port);
        etToken = findViewById(R.id.et_token);
        tvTokenStatus = findViewById(R.id.tv_token_status);
        btnSaveToken = findViewById(R.id.btn_save_token);
        btnClearToken = findViewById(R.id.btn_clear_token);
        cbProxy = findViewById(R.id.cb_proxy);
        rgTheme = findViewById(R.id.rg_theme);
        rbSystem = findViewById(R.id.rb_theme_system);
        rbDark = findViewById(R.id.rb_theme_dark);
        rbLight = findViewById(R.id.rb_theme_light);
        btnTestAll = findViewById(R.id.btn_test_all);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });

        findViewById(R.id.btn_pick_dir).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickDir();
            }
        });

        findViewById(R.id.btn_add).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                addMirror();
            }
        });

        btnTestAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testAll();
            }
        });

        findViewById(R.id.btn_save_proxy).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                saveProxy();
            }
        });

        btnSaveToken.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                verifyAndSaveToken();
            }
        });
        btnClearToken.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmClearToken();
            }
        });

        String theme = Prefs.theme(this);
        themeReady = false;
        rgTheme.check(Prefs.THEME_DARK.equals(theme) ? R.id.rb_theme_dark
                : (Prefs.THEME_LIGHT.equals(theme) ? R.id.rb_theme_light : R.id.rb_theme_system));
        themeReady = true;
        rgTheme.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (!themeReady) return;
                String mode = checkedId == R.id.rb_theme_dark ? Prefs.THEME_DARK
                        : (checkedId == R.id.rb_theme_light ? Prefs.THEME_LIGHT : Prefs.THEME_SYSTEM);
                if (mode.equals(Prefs.theme(SettingsActivity.this))) return;
                // 切换主题前清掉输入框焦点，避免重建后界面自动滚到 Token 输入框
                View focused = getCurrentFocus();
                if (focused != null) focused.clearFocus();
                svSettings.clearFocus();
                Prefs.setTheme(SettingsActivity.this, mode);
                // 只重建当前设置页，不退出设置
                recreate();
            }
        });

        loadPrefs();
        reloadMirrors();
        updateDirLabel();
        updateTokenUi();

        if (savedInstanceState != null) {
            final int scrollY = savedInstanceState.getInt("scroll_y", 0);
            String tr = savedInstanceState.getString("test_result", "");
            if (tr != null && tr.length() > 0) tvTestResult.setText(tr);
            svSettings.post(new Runnable() {
                public void run() {
                    svSettings.scrollTo(0, scrollY);
                }
            });
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (svSettings != null) outState.putInt("scroll_y", svSettings.getScrollY());
        if (tvTestResult != null) outState.putString("test_result", tvTestResult.getText().toString());
    }

    private SharedPreferences cfg() {
        return getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    private void loadPrefs() {
        cbProxy.setChecked(cfg().getBoolean("proxy_on", false));
        etHost.setText(cfg().getString("proxy_host", "127.0.0.1"));
        etPort.setText(cfg().getString("proxy_port", "7890"));
        etToken.setText("");
        // 覆盖更新时保留已保存的 Token；若检测到 1.2 及以前明文旧 Token，自动验证后迁移到加密存储
        TokenStore.migrateLegacy(this, new TokenStore.Listener() {
            public void onTokenMigrated(String login) {
                if (isFinishing() || isDestroyed()) return;
                updateTokenUi();
                toast("已保留旧版本保存的 Token：@" + login);
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        tokenPool.shutdownNow();
    }

    private void verifyAndSaveToken() {
        final String tk = etToken.getText().toString().trim();
        if (tk.length() == 0) {
            toast("请先粘贴 GitHub Token");
            return;
        }
        btnSaveToken.setEnabled(false);
        btnSaveToken.setText("验证中…");
        tokenPool.execute(new Runnable() {
            public void run() {
                try {
                    final GitHubApi.UserInfo u = GitHubApi.verifyToken(SettingsActivity.this, tk);
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            TokenStore.save(SettingsActivity.this, tk, u.login, u.scopes);
                            etToken.setText("");
                            btnSaveToken.setEnabled(true);
                            btnSaveToken.setText("验证并保存");
                            updateTokenUi();
                            String scopeStr = u.scopes.length() == 0 ? "无 scope（仅公开信息）" : u.scopes;
                            toast("验证成功：@" + u.login + " · " + scopeStr);
                        }
                    });
                } catch (final GitHubApi.ApiException e) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            btnSaveToken.setEnabled(true);
                            btnSaveToken.setText("验证并保存");
                            toast("验证失败：" + e.getMessage());
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            btnSaveToken.setEnabled(true);
                            btnSaveToken.setText("验证并保存");
                            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                            toast("验证失败：" + m);
                        }
                    });
                }
            }
        });
    }

    private void updateTokenUi() {
        if (!TokenStore.hasToken(this)) {
            tvTokenStatus.setText("未设置：点「我 Star 的」「我创建的」前需要先验证 Token；直接搜索公开仓库不需要 Token。");
            tvTokenStatus.setTextColor(Util.color(this, R.attr.tSub));
            btnClearToken.setVisibility(View.GONE);
            return;
        }
        String login = TokenStore.getLogin(this);
        String scopes = TokenStore.getScopes(this);
        String lower = scopes.toLowerCase();
        boolean risky = lower.contains("repo") || lower.contains("admin:") || lower.contains("write:") || lower.contains("delete");
        StringBuilder sb = new StringBuilder();
        sb.append("已验证：@").append(login.length() > 0 ? login : "?").append("\n");
        sb.append("Token：").append(TokenStore.masked(this)).append("（本机加密保存）");
        if (risky) {
            sb.append("\n注意：此 Token 带有 ").append(scopes)
                    .append(" 权限，可访问私有仓库；建议换成不勾任何权限的 Classic Token。App 只显示公开仓库。");
            tvTokenStatus.setTextColor(Util.color(this, R.attr.tDanger));
        } else if (scopes.length() == 0) {
            sb.append("\n权限：无 scope（仅公开信息）");
            tvTokenStatus.setTextColor(Util.color(this, R.attr.tSub));
        } else {
            sb.append("\n权限：").append(scopes);
            tvTokenStatus.setTextColor(Util.color(this, R.attr.tSub));
        }
        tvTokenStatus.setText(sb.toString());
        btnClearToken.setVisibility(View.VISIBLE);
    }

    private void confirmClearToken() {
        if (!TokenStore.hasToken(this)) {
            toast("还没有保存 Token");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("清除 Token")
                .setMessage("清除后「我 Star 的」「我创建的」需要重新填写并验证 Token；搜索公开仓库和下载不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        TokenStore.clear(SettingsActivity.this);
                        etToken.setText("");
                        updateTokenUi();
                        toast("Token 已清除");
                    }
                })
                .show();
    }

    private void updateDirLabel() {
        tvDownloadDir.setText(Prefs.hasDir(this)
                ? ("当前：" + (Prefs.dirName(this).length() == 0 ? "已选文件夹" : Prefs.dirName(this)))
                : "未选择");
    }

    private void pickDir() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_DIR);
        } catch (Exception e) {
            toast("系统里没有可用的文件选择器");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_DIR) return;
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            Prefs.setDir(this, uri.toString(), Util.dirName(uri));
            updateDirLabel();
            toast("下载位置已保存");
        }
    }

    private void saveProxy() {
        final boolean enabled = cbProxy.isChecked();
        String host = etHost.getText().toString().trim();
        String port = etPort.getText().toString().trim();
        int p = 0;
        try {
            p = Integer.parseInt(port);
        } catch (Exception ignored) {
        }
        boolean valid = host.length() > 0 && p > 0 && p <= 65535;
        if (enabled && !valid) {
            toast("请填写正确的代理地址与端口");
            return;
        }
        SharedPreferences.Editor ed = cfg().edit().putBoolean("proxy_on", enabled);
        if (valid) {
            ed.putString("proxy_host", host).putString("proxy_port", String.valueOf(p));
        }
        ed.apply();
        String msg = enabled
                ? "已启用 HTTP 代理：" + host + ":" + p + "\n\n之后的下载、搜索与延迟测试都会走这个代理。"
                : "已关闭 HTTP 代理，之后的下载、搜索与延迟测试将直连网络。";
        new AlertDialog.Builder(this)
                .setTitle("保存成功")
                .setMessage(msg)
                .setPositiveButton("确定", null)
                .show();
    }

    private void reloadMirrors() {
        mirrors.clear();
        mirrors.addAll(MirrorStore.load(this));
        rows.clear();
        llMirrors.removeAllViews();
        String sel = MirrorStore.selected(this);
        for (int i = 0; i < mirrors.size(); i++) {
            final MirrorStore.Mirror m = mirrors.get(i);
            View row = getLayoutInflater().inflate(R.layout.item_mirror, llMirrors, false);
            TextView name = row.findViewById(R.id.tv_name);
            TextView prefix = row.findViewById(R.id.tv_prefix);
            RadioButton rb = row.findViewById(R.id.rb);
            TextView del = row.findViewById(R.id.tv_del);

            name.setText(m.name.length() > 0 ? m.name : m.label());
            prefix.setText(m.desc());
            rb.setChecked(m.prefix.equals(sel));
            rb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    MirrorStore.setSelected(SettingsActivity.this, m.prefix);
                    reloadMirrors();
                    toast("已切换到 " + (m.name.length() > 0 ? m.name : m.label()));
                }
            });
            del.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    confirmDelete(m);
                }
            });

            llMirrors.addView(row);
            rows.add(row);
        }
    }

    private void confirmDelete(final MirrorStore.Mirror m) {
        if (mirrors.size() <= 1) {
            toast("至少保留一个镜像源");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("删除镜像源")
                .setMessage("确定删除 " + (m.name.length() > 0 ? m.name : m.label()) + " ？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        List<MirrorStore.Mirror> list = MirrorStore.load(SettingsActivity.this);
                        for (int i = list.size() - 1; i >= 0; i--) {
                            MirrorStore.Mirror x = list.get(i);
                            if (x.prefix.equals(m.prefix) && x.kind == m.kind) list.remove(i);
                        }
                        MirrorStore.save(SettingsActivity.this, list);
                        if (MirrorStore.selected(SettingsActivity.this).equals(m.prefix)) {
                            MirrorStore.setSelected(SettingsActivity.this, list.get(0).prefix);
                        }
                        reloadMirrors();
                    }
                })
                .show();
    }

    private void addMirror() {
        String name = etName.getText().toString().trim();
        String prefix = etPrefix.getText().toString().trim();
        if (prefix.length() > 0 && !prefix.startsWith("http://") && !prefix.startsWith("https://")) {
            toast("前缀需以 http:// 或 https:// 开头");
            return;
        }
        if (name.length() == 0) name = prefix.length() == 0 ? "直连 GitHub" : prefix;
        List<MirrorStore.Mirror> list = MirrorStore.load(this);
        for (MirrorStore.Mirror m : list) {
            if (m.kind == MirrorStore.KIND_PREFIX && m.prefix.equals(prefix)) {
                toast("该镜像已存在");
                return;
            }
        }
        list.add(new MirrorStore.Mirror(name, prefix));
        MirrorStore.save(this, list);
        etName.setText("");
        etPrefix.setText("");
        reloadMirrors();
        toast("已添加镜像源");
    }

    /** 所有镜像同时测速（线程池并发），不再逐个按顺序等待。 */
    private void testAll() {
        if (testing) {
            toast("正在测速中…");
            return;
        }
        testing = true;
        btnTestAll.setEnabled(false);
        btnTestAll.setText("同时测试中…");
        final List<MirrorStore.Mirror> snapshot = new ArrayList<MirrorStore.Mirror>(mirrors);
        final int n = snapshot.size();
        tvTestResult.setText("正在同时测试 " + n + " 个镜像…");
        int sub = Util.color(this, R.attr.tSub);
        for (int i = 0; i < n; i++) setRowStatus(i, snapshot, "测试中…", sub);

        final Object lock = new Object();
        final long[] best = {Long.MAX_VALUE};
        final String[] bestName = {null};
        final int[] okCount = {0};
        final java.util.concurrent.atomic.AtomicInteger left =
                new java.util.concurrent.atomic.AtomicInteger(n);
        final ExecutorService batch = Executors.newFixedThreadPool(Math.min(8, Math.max(1, n)));

        for (int i = 0; i < n; i++) {
            final MirrorStore.Mirror m = snapshot.get(i);
            final int index = i;
            batch.execute(new Runnable() {
                public void run() {
                    final String nm = m.name.length() > 0 ? m.name : m.label();
                    final long ms = Net.latency(SettingsActivity.this, MirrorStore.probeUrl(m));
                    synchronized (lock) {
                        if (ms >= 0) {
                            okCount[0]++;
                            if (ms < best[0]) {
                                best[0] = ms;
                                bestName[0] = nm;
                            }
                        }
                    }
                    ui.post(new Runnable() {
                        public void run() {
                            if (ms < 0) {
                                setRowStatus(index, snapshot, "连接失败",
                                        Util.color(SettingsActivity.this, R.attr.tDanger));
                            } else {
                                int color = ms < 800 ? 0xFF2BB86D : (ms < 2000 ? 0xFFE0913A : 0xFFD9694A);
                                setRowStatus(index, snapshot, ms + " ms", color);
                            }
                            if (left.decrementAndGet() == 0) {
                                String summary;
                                synchronized (lock) {
                                    if (bestName[0] == null) {
                                        summary = "全部镜像不可用，检查网络或尝试开启代理";
                                    } else {
                                        summary = "最快：" + bestName[0] + " · " + best[0]
                                                + " ms（" + okCount[0] + "/" + n + " 个可用，已同时测试）";
                                    }
                                }
                                tvTestResult.setText(summary);
                                btnTestAll.setEnabled(true);
                                btnTestAll.setText("同时测试全部延迟");
                                testing = false;
                                batch.shutdown();
                            }
                        }
                    });
                }
            });
        }
    }

    private void setRowStatus(int index, List<MirrorStore.Mirror> snapshot, String text, int color) {
        if (index < 0 || index >= rows.size()) return;
        View row = rows.get(index);
        TextView prefix = row.findViewById(R.id.tv_prefix);
        prefix.setText(snapshot.get(index).shortUrl() + "  ·  " + text);
        prefix.setTextColor(color);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}