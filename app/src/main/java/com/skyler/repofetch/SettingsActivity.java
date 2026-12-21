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
    private TextView tvTestResult, tvDownloadDir;
    private EditText etName, etPrefix, etHost, etPort, etToken;
    private CheckBox cbProxy;
    private RadioGroup rgTheme;
    private RadioButton rbSystem, rbDark, rbLight;
    private Button btnTestAll;

    private final List<MirrorStore.Mirror> mirrors = new ArrayList<MirrorStore.Mirror>();
    private final List<View> rows = new ArrayList<View>();
    private final Handler ui = new Handler(Looper.getMainLooper());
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

        cbProxy.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                cfg().edit().putBoolean("proxy_on", isChecked).apply();
            }
        });

        findViewById(R.id.btn_save_proxy).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                saveProxy();
            }
        });

        findViewById(R.id.btn_save_token).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                cfg().edit().putString("token", etToken.getText().toString().trim()).apply();
                toast("Token 已保存到本机（当前版本尚未用于任何请求）");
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
                Prefs.setTheme(SettingsActivity.this, mode);
                // 只重建当前设置页，不退出设置
                recreate();
            }
        });

        loadPrefs();
        reloadMirrors();
        updateDirLabel();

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
        etToken.setText(cfg().getString("token", ""));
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
        String host = etHost.getText().toString().trim();
        String port = etPort.getText().toString().trim();
        int p = 0;
        try {
            p = Integer.parseInt(port);
        } catch (Exception ignored) {
        }
        if (host.length() == 0 || p <= 0 || p > 65535) {
            toast("请填写正确的代理地址与端口");
            return;
        }
        cfg().edit().putString("proxy_host", host)
                .putString("proxy_port", String.valueOf(p))
                .putBoolean("proxy_on", cbProxy.isChecked())
                .apply();
        toast("代理设置已保存");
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