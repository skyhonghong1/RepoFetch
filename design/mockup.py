# 生成 design/preview.html（设计稿，非真机截图）
def bar(*v, c='#14A07F'):
    return '<div class="bar">'+''.join(f'<i><b style="width:{x}%;background:{c}"></b></i>' for x in v)+'</div>'
head='<div class="head"><div><h1>RepoFetch</h1><small>安卓GitHub下载</small></div><span>⌕&nbsp;&nbsp;⚙</span></div>'
home=head+'''<div class="hero"><h2>粘贴直链，<br>多线并取。</h2><div class="field">Release 资源下载链接</div>
<div class="row"><span class="paste">粘贴</span><span class="btn lime">解析并下载</span></div><small>● 当前线路：gh-proxy.org　切换 ›</small></div>
<div class="pill">保存到　内部存储/Download/RepoFetch　更改 ›</div><div class="seg"><b>任务 2</b><span>记录 14</span></div>
<div class="card"><div class="line"><h3>app-arm64-v8a.apk</h3><em>62%</em></div><small>example/player · v3.1.0</small>'''+bar(80,64,72,55,90,40,48,47)+'''<small>下载中 · 26.1 MB / 42.0 MB · 32 线程 · 5.4 MB/s</small><div class="end"><span>删除</span><span class="btn tonal">暂停</span></div></div>
<div class="card"><div class="line"><h3>notes-release.apk</h3><em>31%</em></div><small>example/notes · v1.4</small>'''+bar(31,c='#C0392B')+'''<small class="red">已自动重试 3 次仍失败：文件不存在或链接已失效（HTTP 404）</small><div class="end"><span>删除</span><span class="btn fill">重试</span></div></div>'''
def repo(n,d,m): return f'<div class="card"><h3>{n}</h3><small>{d}</small><p class="meta">{m}</p></div>'
search='<h4>‹　搜索仓库</h4><div class="row"><div class="input">player</div><span class="btn fill">搜索</span></div><div class="seg"><b>全范围</b><span>我 Star 的</span><span>我创建的</span></div><p class="note">共 1280 个公开仓库，已加载 30　　刷新</p>'+repo('example/player','轻量级本地音视频播放器','★ 8421　● Kotlin')+repo('sample/music-player','Material 风格音乐播放器','★ 2310　● Java')+repo('demo/tv-player','面向电视的直播播放器','★ 977　● Kotlin')+repo('acme/player-core','可嵌入的播放内核','★ 512　● C++')
def apk(n,s): return f'<div class="card apk"><div><h3>{n}</h3><small>{s}</small></div><em>↓</em></div>'
sheet='<div class="dimmed">'+head+'</div><div class="sheet"><div class="line"><h3>example/player</h3><span>✕</span></div><p class="note">共 23 个版本 · 仅显示 APK</p><h2>v3.1.0</h2><small>2026-12-18　冬季更新</small>'+apk('app-arm64-v8a.apk','42.0 MB')+apk('app-armeabi-v7a.apk','38.6 MB')+'<h2>v3.0.0 · 预发布</h2><small>2026-11-02　全新界面</small>'+apk('app-universal.apk','71.3 MB')+'<h2>v2.9.4</h2><small>2026-09-20</small><p class="note">该版本没有 APK 文件</p></div><div class="badge">✓　已添加下载</div>'
def m(n,u,ms,on=False): return f'<div class="m{" on" if on else ""}"><em>{"◉" if on else "○"}</em><div><h3>{n}</h3><small>{u}</small></div><b style="{"color:#FF8A7A" if ms=="连接失败" else ""}">{ms}</b><span>{"" if n.startswith("直连") else "✕"}</span></div>'
settings='<h4>‹　设置</h4><div class="card"><h3>下载线路</h3><small>点按选用 · 长按拖动排序</small>'+m('gh-proxy.org','https://gh-proxy.org/','212 ms',True)+m('gh-proxy.com','https://gh-proxy.com/','340 ms')+m('ghproxy.net','https://ghproxy.net/','测试中')+m('直连 GitHub','官方源 · 可走代理','连接失败')+'<p class="meta">最快：gh-proxy.org · 212 ms（示例数据）</p><div class="btn fill">同时测试全部延迟</div></div><div class="card"><h3>HTTP 代理</h3><div class="row"><div class="input">127.0.0.1</div><div class="input port">7890</div></div><small>○ 代理已关闭</small><div class="btn fill">保存并开启代理</div></div>'
light=dict(bg='#F1F4F2',sf='#FFFFFF',ink='#0F1F1C',mu='#66756F',pr='#0B6B5A',on='#FFFFFF',to='#E2EDE8',tr='#E4EAE7',fd='#F3F6F4')
dark=dict(bg='#0A100F',sf='#141C1A',ink='#E7F0EC',mu='#8FA19A',pr='#6FDCC0',on='#06241D',to='#1F2D29',tr='#25322E',fd='#0C1412')
def phone(body,label,theme):
    v=';'.join(f'--{k}:{x}' for k,x in theme.items())
    return f'<figure><div class="phone" style="{v}">{body}</div><figcaption>{label}</figcaption></figure>'
css='''body{margin:0;padding:32px;background:#d7ded9;font-family:"Noto Sans CJK SC",sans-serif;display:flex;gap:28px;width:max-content}figure{margin:0}figcaption{text-align:center;margin-top:12px;color:#33453f;font-size:15px}
.phone{width:360px;height:780px;overflow:hidden;position:relative;box-sizing:border-box;padding:18px 16px;background:var(--bg);color:var(--ink);border-radius:34px;font-size:13px;box-shadow:0 18px 40px #0003}
h1{margin:0;font-size:27px;line-height:1.2}h2{margin:14px 0 2px;font-size:22px}h3{margin:0;font-size:14px}h4{margin:6px 0 14px;font-size:20px}small{color:var(--mu);font-size:11.5px;display:block}
.head,.line,.row{display:flex;align-items:center;justify-content:space-between;gap:8px}.head span{font-size:24px}
.hero{background:linear-gradient(135deg,#0C2621,#12473B);border-radius:28px;padding:18px;margin-top:12px;color:#F2FBF6}.hero h2{margin:0;font-size:24px;line-height:1.3}.hero small{color:#9DBDB2;margin-top:10px}
.field{background:var(--fd);color:var(--mu);border-radius:14px;padding:12px;margin:12px 0}.paste{padding:0 16px;font-weight:700}
.btn{border-radius:14px;padding:11px 16px;font-weight:700;text-align:center;white-space:nowrap}.lime{background:#C8F458;color:#122100;flex:1}.fill{background:var(--pr);color:var(--on)}.tonal{background:var(--to);color:var(--pr)}
.pill,.card{background:var(--sf);border-radius:20px;padding:13px 15px;margin-top:10px}.seg{display:flex;background:var(--to);border-radius:18px;padding:4px;margin-top:14px}.seg>*{flex:1;text-align:center;padding:9px;border-radius:14px;color:var(--mu);font-weight:700}.seg b{background:var(--pr);color:var(--on)}
.line em{font-style:normal;font-size:18px;font-weight:700;color:var(--pr)}.bar{display:flex;gap:3px;margin:10px 0 7px}.bar i{flex:1;height:8px;background:var(--tr);border-radius:4px;overflow:hidden}.bar b{display:block;height:100%;border-radius:4px}
.end{display:flex;justify-content:flex-end;align-items:center;gap:20px;color:var(--mu);font-weight:700;margin-top:6px}.red{color:#C0392B}
.input{flex:1;background:var(--fd);border:1px solid var(--tr);border-radius:14px;padding:11px;min-width:0}.port{flex:.4}.note{color:var(--mu);font-size:12px;margin:10px 2px}.meta{color:var(--pr);font-weight:700;font-size:12px;margin:8px 0}
.dimmed{opacity:.25}.sheet{position:absolute;left:0;right:0;bottom:0;top:90px;background:var(--bg);border-radius:28px;padding:18px;box-shadow:0 -10px 30px #0004}.apk{display:flex;justify-content:space-between;align-items:center}.apk em{font-style:normal;color:var(--pr);font-size:22px}
.badge{position:absolute;top:45%;left:50%;transform:translateX(-50%);white-space:nowrap;background:#C8F458;color:#122100;font-weight:700;font-size:18px;padding:17px 28px;border-radius:40px;box-shadow:0 8px 24px #0005}
.m{display:flex;align-items:center;gap:9px;padding:8px 10px;border-radius:16px;margin-top:4px}.m.on{background:var(--to)}.m div{flex:1}.m em{font-style:normal;color:var(--pr);font-size:17px}.m b{color:var(--pr);font-size:12px}.card>.btn,.card .row+small+.btn{margin-top:8px}.card .row{margin:8px 0}'''
open('design/preview.html','w').write('<!doctype html><meta charset="utf-8"><style>'+css+'</style>'+phone(home,'主页',light)+phone(search,'仓库搜索',light)+phone(sheet,'Release 列表',dark)+phone(settings,'设置（深色）',dark))
