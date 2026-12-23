package com.skyler.repofetch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Point;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.DragEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SettingsActivity extends Activity {

    private static final int REQ_DIR = 201;

    private ScrollView svSettings;
    private LinearLayout llMirrors;
    private TextView tvTestResult, tvDownloadDir, tvTokenStatus;
    private EditText etName, etPrefix, etHost, etPort, etToken;
    private CheckBox cbProxy;
    private GlassSwitchDrawable proxySwitch;
    private boolean proxyReady;
    private RadioGroup rgTheme;
    private RadioButton rbSystem, rbDark, rbLight;
    private Button btnTestAll, btnSaveToken, btnClearToken;

    private final List<MirrorStore.Mirror> mirrors = new ArrayList<MirrorStore.Mirror>();
    private final List<View> rows = new ArrayList<View>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService tokenPool = Executors.newSingleThreadExecutor();
    private boolean testing;
    private boolean themeReady;
    private ExecutorService testBatch;
    private int dragIndex = -1;
    private int dragStartIndex = -1;
    private View dragRow;
    private float dragTouchX;
    private float dragTouchY;

    private static class MirrorDragInfo {
    }

    /** 拖动阴影保持按住手柄时的位置，跟手移动，不瞬移。 */
    private static class RowDragShadowBuilder extends View.DragShadowBuilder {
        private final float touchX;
        private final float touchY;

        RowDragShadowBuilder(View view, float touchX, float touchY) {
            super(view);
            this.touchX = touchX;
            this.touchY = touchY;
        }

        @Override
        public void onProvideShadowMetrics(Point shadowSize, Point shadowTouchPoint) {
            View v = getView();
            int w = Math.max(1, v.getWidth());
            int h = Math.max(1, v.getHeight());
            shadowSize.set(w, h);
            int x = (int) Math.max(0, Math.min(w, touchX));
            int y = (int) Math.max(0, Math.min(h, touchY));
            shadowTouchPoint.set(x, y);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ThemeUtil.apply(this);
        setContentView(R.layout.activity_settings);
        ThemeUtil.installBackdrop(this);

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
        setupProxySwitch();
        rgTheme = findViewById(R.id.rg_theme);
        rbSystem = findViewById(R.id.rb_theme_system);
        rbDark = findViewById(R.id.rb_theme_dark);
        rbLight = findViewById(R.id.rb_theme_light);
        btnTestAll = findViewById(R.id.btn_test_all);

        Util.bindClear(etName, findViewById(R.id.btn_clear_mirror_name));
        Util.bindClear(etPrefix, findViewById(R.id.btn_clear_mirror_prefix));
        Util.bindClear(etToken, findViewById(R.id.btn_clear_token_input));
        setupMirrorDrag();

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

    @Override
    protected void onRestoreInstanceState(Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        // 动态镜像行共用同一个单选 id，系统恢复视图状态时会把选中态冲掉；
        // 这里按持久化的实际镜像源重建列表，保证主题切换 / 旋转后选中玻璃圆片与真实状态一致。
        reloadMirrors();
    }

    private SharedPreferences cfg() {
        return getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    private void loadPrefs() {
        proxyReady = false;
        cbProxy.setChecked(cfg().getBoolean("proxy_on", false));
        if (proxySwitch != null) proxySwitch.syncTo(cbProxy.isChecked());
        etHost.setText(cfg().getString("proxy_host", "127.0.0.1"));
        etPort.setText(cfg().getString("proxy_port", "7890"));
        proxyReady = true;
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
        if (testBatch != null) testBatch.shutdownNow();
        ui.removeCallbacksAndMessages(null);
    }

    private void verifyAndSaveToken() {
        final String tk = etToken.getText().toString().trim();
        if (tk.length() == 0) {
            toast("请先粘贴 GitHub Token");
            return;
        }
        btnSaveToken.setEnabled(false);
        btnSaveToken.setText("验证中…");
        final Context appCtx = getApplicationContext();
        tokenPool.execute(new Runnable() {
            public void run() {
                try {
                    final GitHubApi.UserInfo u = GitHubApi.verifyToken(appCtx, tk);
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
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
                            if (isFinishing() || isDestroyed()) return;
                            btnSaveToken.setEnabled(true);
                            btnSaveToken.setText("验证并保存");
                            toast("验证失败：" + e.getMessage());
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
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
        String lower = scopes.toLowerCase(Locale.US);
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

    /** 液态玻璃代理开关：点击切换，按住左右滑动调节，切换后立即保存并生效。 */
    private void setupProxySwitch() {
        final float density = getResources().getDisplayMetrics().density;
        final int switchGap = Math.round(6 * density);
        proxySwitch = new GlassSwitchDrawable(this);
        cbProxy.setButtonDrawable(new InsetDrawable(proxySwitch, 0, 0, switchGap, 0));
        cbProxy.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (!proxyReady) return;
                applyProxySwitch(isChecked);
            }
        });
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final float switchZone = 64f * density;
        // 与 GlassSwitchDrawable 的几何一致：轨道宽 48dp，圆钮 22dp，左右各留 3dp。
        final float knobCenterStart = 14f * density;
        final float knobTravel = 20f * density;
        cbProxy.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (event.getX() > switchZone) return false;
                        downX = event.getX();
                        downY = event.getY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getX() - downX;
                        float dy = event.getY() - downY;
                        if (!dragging && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                            dragging = true;
                        }
                        if (dragging) {
                            proxySwitch.setDragFraction((event.getX() - knobCenterStart) / knobTravel);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            boolean target = proxySwitch.getFraction() >= 0.5f;
                            if (target != cbProxy.isChecked()) {
                                // 触发 OnCheckedChangeListener，由 applyProxySwitch 统一校验并持久化。
                                cbProxy.setChecked(target);
                            } else {
                                proxySwitch.settleTo(target);
                            }
                        } else {
                            cbProxy.performClick();
                        }
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        if (dragging && proxySwitch != null) proxySwitch.settleTo(cbProxy.isChecked());
                        dragging = false;
                        return true;
                    default:
                        return true;
                }
            }
        });
    }

    private int parseProxyPort(String port) {
        try {
            return Integer.parseInt(port == null ? "" : port.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /** 开关切换立即保存：打开即保存并启用，关闭即关闭代理并让后续请求断开 HTTP 代理。 */
    private void applyProxySwitch(boolean enabled) {
        String host = etHost.getText().toString().trim();
        int port = parseProxyPort(etPort.getText().toString());
        boolean valid = host.length() > 0 && port > 0 && port <= 65535;
        if (enabled && !valid) {
            proxyReady = false;
            cbProxy.setChecked(false);
            proxyReady = true;
            if (proxySwitch != null) proxySwitch.settleTo(false);
            toast("请填写正确的代理地址与端口");
            return;
        }
        SharedPreferences.Editor ed = cfg().edit().putBoolean("proxy_on", enabled);
        if (valid) {
            ed.putString("proxy_host", host).putString("proxy_port", String.valueOf(port));
        }
        ed.apply();
        if (proxySwitch != null) proxySwitch.settleTo(enabled);
        toast(enabled ? "已保存并开启 HTTP 代理" : "已关闭并断开 HTTP 代理");
    }

    private void saveProxy() {
        final boolean enabled = cbProxy.isChecked();
        String host = etHost.getText().toString().trim();
        int p = parseProxyPort(etPort.getText().toString());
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
        if (proxySwitch != null) proxySwitch.settleTo(enabled);
        String msg = enabled
                ? "已启用 HTTP 代理：" + host + ":" + p
                + "\n\nHTTP 代理只作用于「直连 GitHub」（直连下载、直连 API 与直连签名链接）。选择镜像源时，公开仓库搜索优先使用所选镜像且不走代理。"
                : "已关闭 HTTP 代理，直连 GitHub 将直接连接网络；其他镜像源不受影响。";
        new AlertDialog.Builder(this)
                .setTitle("保存成功")
                .setMessage(msg)
                .setPositiveButton("确定", null)
                .show();
    }

    private void setupMirrorDrag() {
        llMirrors.setOnDragListener(new View.OnDragListener() {
            public boolean onDrag(View v, DragEvent event) {
                switch (event.getAction()) {
                    case DragEvent.ACTION_DRAG_STARTED:
                        return event.getLocalState() instanceof MirrorDragInfo;
                    case DragEvent.ACTION_DRAG_ENTERED:
                        return dragRow != null;
                    case DragEvent.ACTION_DRAG_LOCATION:
                        if (dragRow != null) moveDraggedRow(event.getY());
                        return true;
                    case DragEvent.ACTION_DROP:
                        return dragRow != null;
                    case DragEvent.ACTION_DRAG_ENDED:
                        finishDrag();
                        return true;
                    default:
                        return dragRow != null;
                }
            }
        });
    }

    private void moveDraggedRow(float y) {
        if (dragRow == null || rows.size() <= 1) return;
        int rowH = dragRow.getHeight();
        int margin = 0;
        ViewGroup.LayoutParams lp = dragRow.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            margin = ((ViewGroup.MarginLayoutParams) lp).bottomMargin;
        }
        float stride = rowH + margin;
        if (stride <= 0f) return;
        int target = (int) (y / stride);
        if (target < 0) target = 0;
        if (target >= rows.size()) target = rows.size() - 1;
        if (target == dragIndex) return;

        MirrorStore.Mirror movedMirror = mirrors.remove(dragIndex);
        mirrors.add(target, movedMirror);
        View movedRow = rows.remove(dragIndex);
        rows.add(target, movedRow);
        llMirrors.removeView(movedRow);
        llMirrors.addView(movedRow, target);
        dragIndex = target;
    }

    private void finishDrag() {
        if (dragRow == null) return;
        View row = dragRow;
        int start = dragStartIndex;
        int end = dragIndex;
        row.setAlpha(1f);
        dragRow = null;
        dragIndex = -1;
        dragStartIndex = -1;
        if (start >= 0 && end >= 0 && start != end) {
            MirrorStore.save(SettingsActivity.this, mirrors);
            toast("镜像顺序已保存");
        }
    }

    private void reloadMirrors() {
        mirrors.clear();
        mirrors.addAll(MirrorStore.load(this));
        rows.clear();
        llMirrors.removeAllViews();
        String sel = MirrorStore.selected(this);
        for (int i = 0; i < mirrors.size(); i++) {
            final MirrorStore.Mirror m = mirrors.get(i);
            final View row = getLayoutInflater().inflate(R.layout.item_mirror, llMirrors, false);
            row.setTag(m.prefix);
            TextView name = row.findViewById(R.id.tv_name);
            TextView prefix = row.findViewById(R.id.tv_prefix);
            RadioButton rb = row.findViewById(R.id.rb);
            rb.setButtonDrawable(new GlassRadioDrawable(SettingsActivity.this));
            TextView del = row.findViewById(R.id.tv_del);
            ImageView handle = row.findViewById(R.id.iv_drag_handle);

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
            if (m.isDirect()) {
                del.setVisibility(View.GONE);
            } else {
                del.setVisibility(View.VISIBLE);
                del.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        confirmDelete(m);
                    }
                });
            }

            handle.setOnTouchListener(new View.OnTouchListener() {
                public boolean onTouch(View v, MotionEvent e) {
                    if (e.getAction() == MotionEvent.ACTION_DOWN) {
                        int[] loc = new int[2];
                        row.getLocationOnScreen(loc);
                        dragTouchX = e.getRawX() - loc[0];
                        dragTouchY = e.getRawY() - loc[1];
                    }
                    return false;
                }
            });
            handle.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    if (testing) {
                        toast("测速中，暂时不能调整顺序");
                        return true;
                    }
                    int idx = rows.indexOf(row);
                    if (idx < 0 || rows.size() <= 1) return true;
                    dragIndex = idx;
                    dragStartIndex = idx;
                    dragRow = row;
                    row.setAlpha(0.25f);
                    MirrorDragInfo info = new MirrorDragInfo();
                    ClipData data = ClipData.newPlainText("mirror_order", "move");
                    v.startDragAndDrop(data,
                            new RowDragShadowBuilder(row, dragTouchX, dragTouchY), info, 0);
                    return true;
                }
            });

            llMirrors.addView(row);
            rows.add(row);
        }
    }

    private void confirmDelete(final MirrorStore.Mirror m) {
        if (m.isDirect()) {
            toast("直连 GitHub 不可删除");
            return;
        }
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
                            if (!x.isDirect() && x.prefix.equals(m.prefix) && x.kind == m.kind) list.remove(i);
                        }
                        MirrorStore.save(SettingsActivity.this, list);
                        if (MirrorStore.selected(SettingsActivity.this).equals(m.prefix)) {
                            List<MirrorStore.Mirror> after = MirrorStore.load(SettingsActivity.this);
                            if (!after.isEmpty()) MirrorStore.setSelected(SettingsActivity.this, after.get(0).prefix);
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
            if (m.prefix.equals(prefix)) {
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
        final Context appCtx = getApplicationContext();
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
        final ExecutorService batch = Executors.newFixedThreadPool(Math.max(1, n));
        testBatch = batch;

        for (int i = 0; i < n; i++) {
            final MirrorStore.Mirror m = snapshot.get(i);
            final int index = i;
            batch.execute(new Runnable() {
                public void run() {
                    final String nm = m.name.length() > 0 ? m.name : m.label();
                    final long ms = Net.latencyForMirror(appCtx, m);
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
                            if (isFinishing() || isDestroyed()) return;
                            if (ms < 0) {
                                setRowStatus(index, snapshot, "连接失败",
                                        Util.color(SettingsActivity.this, R.attr.tDanger));
                            } else {
                                int color = ms < 800 ? Util.color(SettingsActivity.this, R.attr.tOk)
                                        : (ms < 2000 ? Util.color(SettingsActivity.this, R.attr.tWarn)
                                        : Util.color(SettingsActivity.this, R.attr.tSlow));
                                setRowStatus(index, snapshot, ms + " ms", color);
                            }
                            if (left.decrementAndGet() == 0) {
                                String summary;
                                synchronized (lock) {
                                    if (bestName[0] == null) {
                                        summary = "全部镜像不可用，请检查网络（HTTP 代理只影响直连 GitHub）";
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
                                if (testBatch == batch) testBatch = null;
                            }
                        }
                    });
                }
            });
        }
    }

    private void setRowStatus(int index, List<MirrorStore.Mirror> snapshot, String text, int color) {
        if (index < 0 || index >= snapshot.size()) return;
        MirrorStore.Mirror target = snapshot.get(index);
        View row = null;
        for (View r : rows) {
            Object tag = r.getTag();
            if (tag instanceof String && tag.equals(target.prefix)) {
                row = r;
                break;
            }
        }
        if (row == null) return;
        TextView prefix = row.findViewById(R.id.tv_prefix);
        prefix.setText(target.shortUrl() + "  ·  " + text);
        prefix.setTextColor(color);
    }

    private void toast(String msg) {
        GlassToast.show(this, msg);
    }
}