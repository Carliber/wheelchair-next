// 轮椅Mod 终端原型 v30 · 分辨率/DPI/格子三轴自适应模拟器 (全部页面共用框架; 不依赖 common.js 旧档位表)。
// v30: 列表页从「居中浮窗」迁移到画布构图 (全宽面板 + 底锚背包), 与存储页同一套构图律; 自造绿色清零。
// 输入四元组: 游戏窗口 res=WxH × GUI 缩放档 gs(0自动/1/2/3) × Unicode(uni, 中文语言或强制Unicode字体) × CSS 预览倍率 z。
//
// 画布算法 = ScaledResolution 构造函数逐行 (forgeBin-1.7.10-10.13.4.1614 javap, 2026-12-01):
//   f=1; k = gs==0 ? 1000 : gs;
//   while (f<k && floor(w/(f+1))>=320 && floor(h/(f+1))>=240) f++;
//   if (isUnicode && f%2!=0 && f!=1) f--;      // isUnicode = LanguageManager.isCurrentLocaleUnicode() || forceUnicodeFont
//                                              // → 中文客户端奇数档(≠1)强制-1: 手设"大(3)"实跑 2 档
//   画布 = ceil(w/f) × ceil(h/f)
//
// 布局律 (本规格定义, 不照抄旧版左侧竖轨/固定 214 宽; 全部坐标=游戏 GUI px, 渲染 ×z):
//   三轴 = 分辨率(窗口 WxH) → factor → 画布 | GUI 缩放/Unicode 档(gs,uni) → factor | 格子(槽 18px 恒定居中网格)
//   存储页(画布W≥418): 全宽网格+底行[合成|背包|拆解]; 列数 = floor((画布W-22)/18) ∈ 9..120, 行数 = floor((画布H-144)/18) ∈ 3..60
//   存储页(窄画布兜底): 双列分区 — 存储左列(网格+背包对齐) / 加工右列(合成+拆解对齐); 列数 = floor((画布W-144)/18) ∈ 8..15
//   列表页(v30 画布构图, 同存储页无外窗): 切换器 + 全宽面板(统一页头带 14 + 行卡) + 居中背包;
//     行数 = floor((画布H-136)/24) ∈ 3..40, 行卡宽 = 画布W-23 (面板内宽减滚动条)
//   上限 120列/60行 是对现源码 clamp 3..10 行/9 列固定的放宽提案 (虚拟槽纯客户端, 无协议改动) — 待拍板
//   选中态 = 原版创造页签式平灰 (.sel), 不用自造绿色; 悬停 = 原版 widgets 蓝系
var P = (function(){
  function q(k,d){ var m=location.search.match(new RegExp('[?&]'+k+'=([^&]*)')); return m?m[1]:d; }
  var r=q('res','1920x1080').split('x');
  var v=q('v','grid'); if(v!=='grid'&&v!=='craft'&&v!=='decon') v='grid';
  return { rw:Math.max(320,+r[0]||1920), rh:Math.max(240,+(r[1]||1080)),
           gs:Math.min(3,Math.max(0,+q('gs',0)||0)),
           uni:q('uni','1')==='0'?0:1,
           v:v,
           z:Math.min(4,Math.max(1,+q('z',2)||2)) };
})();
function px(v){ return v*P.z; }
function abs(x,y,w,h){ return 'position:absolute;left:'+px(x)+'px;top:'+px(y)+'px;'+(w!==undefined?'width:'+px(w)+'px;':'')+(h!==undefined?'height:'+px(h)+'px;':''); }
function div(x,y,w,h,inner,extra){ return '<div style="'+abs(x,y,w,h)+(extra||'')+'">'+(inner||'')+'</div>'; }
// 选中态样式注入 (只影响加载本框架的页面): 平灰面板色+深字, 无渐变无内高光 — 原版创造页签"融合"观感
document.head.insertAdjacentHTML('beforeend','<style>.btn.sel,.btn.sel:hover{background:#c6c6c6;color:#404040;box-shadow:none;}</style>');

// ---------- ScaledResolution ----------
function scaleFactor(w,h,gs,uni){
  var f=1, k=(gs===0?1000:gs);
  while(f<k && Math.floor(w/(f+1))>=320 && Math.floor(h/(f+1))>=240) f++;
  if(uni && f%2!==0 && f!==1) f--;
  return f;
}
// ---------- 布局律 ----------
var LO = { PAD:4, TAB_Y:4, TAB_H:12, TOOL_Y:19, TOOL_H:12, GRID_Y:32,
           ROWS_MIN:3, ROWS_MAX:60, COLS_MIN:9, COLS_MAX:120,
           LROWS_MIN:3, LROWS_MAX:40, PANEL_W:118,
           ROW_H:16, LIST_HEAD:16, INV_H:90, CHROME:138,      // 行卡页/物品格页: 18+页头16+底框6+4+背包90+4
           SET_W:240, SET_ROW_H:24, SET_CHROME:48 };           // 设置页: 窄面板居中, 无背包 (18+页头16+底框6+底隙8)
function layout(rw,rh,kind,opt){
  var f=scaleFactor(rw,rh,P.gs,P.uni);
  var cw=Math.ceil(rw/f), ch=Math.ceil(rh/f);      // 画布 = 窗口分辨率 ÷ factor (ScaledResolution)
  var availW=cw-2*LO.PAD, availH=ch-2*LO.PAD;
  var rows, winH, mode, winW, cols=0;
  if(kind==='list'){                                // 行卡页(能源/加速): 全宽面板, 单行行卡 16 节距 + 底锚背包
    rows=Math.max(LO.LROWS_MIN,Math.min(LO.LROWS_MAX,Math.floor((availH-LO.CHROME)/LO.ROW_H)));
    mode='list'; winW=availW; winH=rows*LO.ROW_H+LO.CHROME;
  } else if(kind==='inv'){                          // 物品格页(生物/农场/牧场/刷怪塔): 18 槽阵 + 页头 + 底锚背包
    cols=Math.max(LO.COLS_MIN,Math.min(LO.COLS_MAX,Math.floor((availW-22)/18)));
    rows=Math.max(3,Math.min(LO.ROWS_MAX,Math.floor((availH-LO.CHROME)/18)));
    mode='inv'; winW=availW; winH=rows*18+LO.CHROME;
  } else if(kind==='set'){                          // 设置页(手杖/设置): 窄面板居中, 不画物品栏
    winW=Math.min(LO.SET_W,availW);
    var maxRows=Math.max(3,Math.min(20,Math.floor((availH-LO.SET_CHROME)/LO.SET_ROW_H)));
    rows=Math.min(maxRows,(opt&&opt.rows)||maxRows);   // 面板按内容行数收高, 不拉满
    mode='set'; winH=18+rows*LO.SET_ROW_H+LO.LIST_HEAD+6+8;
  } else if (availW >= 418) {                       // 存储页 = 画布构图: 全宽网格 + 底行[合成|背包|拆解]
    // 高: 页签条14+4 + 网格面板(工具行12+2+槽阵+框6 = rows*18+20) + 4 + 底行94 + 4 = rows*18+140
    var cols2=Math.max(9,Math.min(LO.COLS_MAX,Math.floor((availW-22)/18)));
    rows=Math.max(LO.ROWS_MIN,Math.min(LO.ROWS_MAX,Math.floor((availH-144)/18)));
    winW=Math.max(cols2*18+22, 418); winH=rows*18+140; mode='hudBottom';
  } else {                                          // 窄画布(<418)兜底: 双列分区 — 存储左(网格+背包) / 加工右(合成+拆解)
    var cols2=Math.max(8,Math.min(15,Math.floor((availW-144)/18)));
    rows=Math.max(LO.ROWS_MIN,Math.min(LO.ROWS_MAX,Math.floor((availH-140)/18)));
    winW=cols2*18+144; winH=rows*18+136; mode='hud';
    var L2={ cw:cw, ch:ch, f:f, cols:cols2, rows:rows, mode:mode, kind:'grid',
             winW:winW, winH:winH,
             x:LO.PAD+Math.max(0,Math.floor((availW-winW)/2)),
             y:LO.PAD+Math.max(0,Math.floor((availH-winH)/2)),
             warn:(winW>availW||winH>availH)?'溢出!':'' };
    return L2;
  }
  return { cw:cw, ch:ch, f:f, cols:(kind==='inv'?cols:(mode==='list'||mode==='set'?0:cols2)), rows:rows, mode:mode, kind:kind||'grid',
           winW:winW, winH:winH, x:LO.PAD+Math.max(0,Math.floor((availW-winW)/2)), y:LO.PAD+Math.max(0,Math.floor((availH-winH)/2)),
           warn:(winW>availW||winH>availH)?'溢出!':'' };
}
// 纵向 y 表: 列表页=窗内坐标; 存储页=画布构图各岛坐标 (全部由 L 派生)
function ymap(L){
  if(L.kind==='list'||L.kind==='inv'){              // 画布构图: 面板顶 = y+18 (切换器下), 背包底锚居中
    var rh=(L.kind==='list')?LO.ROW_H:18;
    var lgy=L.y+18, lgh=L.rows*rh+LO.LIST_HEAD+6;
    return { gy:lgy, gh:lgh, listY:lgy+LO.LIST_HEAD, listH:L.rows*rh-2, cols:L.cols||0,
             ix:L.x+Math.floor((L.winW-174)/2), iy:lgy+lgh+4, invW:174 };
  }
  if(L.kind==='set'){                               // 设置页: 窄面板居中, 无背包
    var sgy=L.y+18, sgh=L.rows*LO.SET_ROW_H+LO.LIST_HEAD+6;
    return { gy:sgy, gh:sgh, listY:sgy+LO.LIST_HEAD, listH:L.rows*LO.SET_ROW_H-2 };
  }
  var gy=L.y+18;                                    // 切换器占 y+2..y+14, 面板顶 = y+18
  var gw=L.cols*18+22, gh=L.rows*18+7;              // 纯槽面板: 顶 pad 4 + rows*18 + 底框 3 → +7
  var ix=L.x+Math.floor((L.winW-174)/2);            // 背包=构图居中 (底行中位, 两翼合成/拆解)
  if(L.mode==='hudBottom'){                         // 全宽网格 + 底行[合成|背包居中|拆解]
    var gx=L.x, gy=L.y+18;
    var gw=L.cols*18+22, gh=L.rows*18+20;
    var cy=gy+gh+4;
    return { gx:gx, gy:gy, gw:gw, gh:gh, toolY:gy+4, gridY:gy+18,
             ix:ix, iy:cy, invW:174,
             cx:L.x, cy:cy, dx:L.x+L.winW-118, dy:cy };
  }
  var gx=L.x;                                       // 窄画布兜底: 存储左列(网格, 背包对齐其下) / 加工右列(合成上, 拆解对齐其下)
  var gw=L.cols*18+22, gh=L.rows*18+20, by=gy+gh+4;
  return { gx:gx, gy:gy, gw:gw, gh:gh, toolY:gy+4, gridY:gy+18,
           ix:gx+Math.max(0,Math.floor((gw-176)/2)), iy:by, invW:176,
           cx:gx+gw+4, cy:gy, dx:gx+gw+4, dy:by };
}
// ---------- vanilla 控件 (调色板=GuiStoragePage.java:40-50, 槽 18 节奏) ----------
// 面板壳 = 原版: 1px #030303 外框 + 2px bevel(#fff/#555) + #c6c6c6 面 (画布构图用, 无外窗)
function canvasPanel(x,y,w,h,title){
  var s='<div class="win" style="'+abs(x,y,w,h)+'border:'+px(1)+'px solid #030303">'+
    div(1,1,w-2,2,'','background:#fff')+div(1,1,2,h-2,'','background:#fff')+
    div(1,h-3,w-2,2,'','background:#555')+div(w-3,1,2,h-2,'','background:#555');
  if(title) s+=txt(7,5,title);
  return s+'</div>';
}
// 背包面板 (画布构图底锚): 174×90, 27 格 + 4px 隙 + 快捷栏
function canvasInv(L,Y){
  var iw=Y.invW||174, ix=Y.ix, iy=Y.iy;
  return canvasPanel(ix,iy,iw,LO.INV_H,'')+
    slots(ix+Math.floor((iw-162)/2)+1,iy+8,27)+slots(ix+Math.floor((iw-162)/2)+1,iy+66,9);
}
function slot(x,y){ return '<div class="slot" style="'+abs(x-1,y-1)+'"></div>'; }
function slots(x,y,n,cols){ cols=cols||9; var h=''; for(var i=0;i<n;i++) h+=slot(x+(i%cols)*18,y+Math.floor(i/cols)*18); return h; }
function btn(x,y,w,h,txt,cls,onclick){ return '<div class="btn'+(cls?' '+cls:'')+'" style="'+abs(x,y,w,h)+'line-height:'+px(h-2)+'px;font-size:'+px(8)+'px"'+(onclick?' onclick="'+onclick+'"':'')+'>'+txt+'</div>'; }
function txt(x,y,s,extra){ return '<div class="t" style="'+abs(x,y)+(extra||'')+'">'+s+'</div>'; }
function rule(x,y,w){ return div(x,y,w,1,'','background:#999'); }
function vbar(x,y,h,ratio){ var ky=y+2+Math.round((h-4-24)*ratio);
  return div(x,y,8,h,'','background:#8b8b8b;border:'+px(1)+'px solid;border-color:#373737 #fff #fff #373737')+
         div(x,ky,8,24,'','background:#c6c6c6;border:'+px(1)+'px solid;border-color:#fff #555 #555 #fff'); }
function arrow(x,y){ return '<div class="arrow" style="'+abs(x,y,24,16)+'"><div class="base"></div></div>'; }
// 行卡 (行卡页): 单行 14 高 / 节距 16 — 名称+类型+数值一行放下 (旧版窄栏才拆两行)
var _rw=160;
function rowS(i,st,l1,right){ var r='', x=_rw-2, k;
  if(right) for(k=0;k<right.length;k++){ x-=right[k].w; r+=btn(x,1,right[k].w,12,right[k].t,right[k].cls); x-=2; }
  return '<div class="row" style="'+abs(0,i*16,_rw,14)+'background:rgba(0,0,0,.14);border:'+px(1)+'px solid #9a9a9a">'+
    div(2,3,8,8,'','background:'+st+';border:'+px(1)+'px solid #030303')+
    '<div class="l1" style="'+abs(13,3,x-13)+'">'+l1+'</div>'+r+'</div>'; }
// 设置行卡 (设置页): 两行 22 高 / 节距 24 — 名称+说明一行放不下于 240 窄面板; st 为空时不画状态点
function row(i,st,l1,l2,right){ var r='', x=_rw-2, k;
  if(right) for(k=0;k<right.length;k++){ x-=right[k].w; r+=btn(x,4,right[k].w,12,right[k].t,right[k].cls); x-=2; }
  var tx=st?13:7, tw=x-tx-2;
  return '<div class="row" style="'+abs(0,i*24,_rw,22)+'background:rgba(0,0,0,.14);border:'+px(1)+'px solid #9a9a9a">'+
    (st?div(2,5,8,8,'','background:'+st+';border:'+px(1)+'px solid #030303'):'')+
    '<div class="l1" style="'+abs(tx,2,tw)+'">'+l1+'</div><div class="l2" style="'+abs(tx,12,tw)+'">'+l2+'</div>'+r+'</div>'; }
function R(t,w,cls){ return {t:t,w:w,cls:cls}; }
// 物品格 (物品格页): 18 footprint = 16 slot + 1 bevel; 内部 16×16 物品块 + 右下角数量; ready = 内框亮黄
function cell(x,y,fill,count,title,ready){
  return '<div class="slot" style="'+abs(x-1,y-1)+'"'+(title?' title="'+title+'"':'')+'>'+
    div(0,0,16,16,'','background:'+fill+';border:'+px(1)+'px solid '+(ready?'#ffff55':'#555'))+
    (count===undefined||count===null?'':'<div class="t" style="'+abs(6,8,10,8)+'text-align:right;color:#fff;text-shadow:'+px(1)+'px '+px(1)+'px 0 #303030">'+count+'</div>')+
    '</div>';
}
// ---------- 共享部件 ----------
var MAIN=[['storage','存储'],['ench','附魔'],['energy','能源'],['accel','加速'],
          ['farm','农场'],['ranch','牧场'],['spawner','刷怪塔'],['mobs','生物']];
var PIN=[['staff','手杖'],['settings','设置']];
var CUR='storage';
// 页面切换器 (AE2 附属通用无线元件式点击循环, 不做一排页签钮): [‹] 当前页名 [›]
// ‹› = 相邻页双向循环 (顺序=存储→附魔→能源→加速→农场→牧场→刷怪塔→生物→手杖→设置→存储); 点页名 = 回存储主页; 页名平灰 .sel = 当前页指示
function navPager(x0){
  var pages=MAIN.concat(PIN), idx=0, i;
  for(i=0;i<pages.length;i++) if(pages[i][0]===CUR) idx=i;
  var prev=pages[(idx-1+pages.length)%pages.length], next=pages[(idx+1)%pages.length];
  return btn(x0,LO.TAB_Y,12,LO.TAB_H,'‹','','location.href=\''+link(prev[0])+'\'')+
         btn(x0+14,LO.TAB_Y,34,LO.TAB_H,pages[idx][1],'sel','location.href=\''+link('storage')+'\'')+
         btn(x0+50,LO.TAB_Y,12,LO.TAB_H,'›','','location.href=\''+link(next[0])+'\'');
}
// 行卡页体: 切换器 + 全宽面板(页头带 + 单行行卡) + 滚动条 + 底锚背包
function listBody(L,Y,title,rows,extra){
  _rw=L.winW-23;                                   // 面板内宽 - 左右 7 边 - 8 滚动条 - 1
  var h=navPager(Math.floor((L.winW-62)/2));
  h+=canvasPanel(L.x,Y.gy,L.winW,Y.gh,title||'');
  h+=div(L.x+7,Y.gy+LO.LIST_HEAD-2,L.winW-16,1,'','background:#999');   // 页头分隔细线 (与内容留 1px)
  h+='<div style="'+abs(L.x+7,Y.listY,_rw,Y.listH)+'overflow:hidden"><div style="position:relative">'+rows.join('')+'</div></div>';
  h+=vbar(L.x+L.winW-12,Y.listY,Y.listH+2,0.35);
  if(extra) h+=extra;
  h+=canvasInv(L,Y);
  return h;
}
// 物品格页体: 切换器 + 全宽面板(页头带 + 18 槽阵) + 滚动条 + 底锚背包
function slotBody(L,Y,title,cells,extra){
  var h=navPager(Math.floor((L.winW-62)/2));
  h+=canvasPanel(L.x,Y.gy,L.winW,Y.gh,title||'');
  h+=div(L.x+7,Y.gy+LO.LIST_HEAD-2,L.winW-16,1,'','background:#999');
  var x0=L.x+7, y0=Y.listY, i;
  for(i=0;i<cells.length;i++) h+=cell(x0+(i%Y.cols)*18, y0+Math.floor(i/Y.cols)*18, cells[i][0], cells[i][1], cells[i][2], cells[i][3]);
  h+=vbar(L.x+L.winW-12,Y.listY,Y.listH+2,0.35);
  if(extra) h+=extra;
  h+=canvasInv(L,Y);
  return h;
}
// 设置页体: 窄面板居中 + 两行行卡, 无物品栏
function setBody(L,Y,title,rows,extra){
  var h=navPager(Math.floor((L.winW-62)/2));
  h+=canvasPanel(L.x,Y.gy,L.winW,Y.gh,title||'');
  h+=div(L.x+7,Y.gy+LO.LIST_HEAD-2,L.winW-16,1,'','background:#999');
  h+='<div style="'+abs(L.x+7,Y.listY,_rw,Y.listH)+'overflow:hidden"><div style="position:relative">'+rows.join('')+'</div></div>';
  if(extra) h+=extra;
  return h;
}
// ---------- 模拟器装配 ----------
function Q(){ return 'res='+P.rw+'x'+P.rh+'&gs='+P.gs+'&uni='+P.uni+'&z='+P.z; }
function link(page){ return page+'.html?'+Q(); }
function go(k,v){ location.href=location.pathname+'?'+k+'='+v+'&'+Q().split('&').filter(function(x){return x.indexOf(k+'=')!==0;}).join('&'); }
function mount(pageBuilder,kind,opt){
  var L=layout(P.rw,P.rh,kind,opt), Y=ymap(L);
  _rw=(L.kind==='list')?L.winW-23:(L.kind==='set')?L.winW-16:160;  // 行卡宽在回调构建行之前就位 (预建行=踩旧值的坑, 2026-12-01)
  document.documentElement.style.setProperty('--z',P.z);
  document.getElementById('bar').style.width=px(L.cw)+'px';
  // 控制条 (规格工具, 非游戏 UI): 分辨率 / 缩放档 / Unicode / 预览倍率, 全部循环钮
  var RES=[[854,480],[1280,720],[1366,768],[1600,900],[1920,1080],[2560,1440],[3840,2160]];   // 854×480 = 1.7.10 启动器默认窗
  var ri=-1; for(var i=0;i<RES.length;i++) if(RES[i][0]===P.rw&&RES[i][1]===P.rh) ri=i;
  var b='';
  b+=btn(0,3,104,14,P.rw+'×'+P.rh,'','go(\'res\',\''+RES[(ri+1)%RES.length][0]+'x'+RES[(ri+1)%RES.length][1]+'\')');
  b+=btn(108,3,72,14,'缩放:'+(P.gs===0?'自动':P.gs),'','go(\'gs\','+((P.gs+1)%4)+')');
  b+=btn(184,3,72,14,'Unicode:'+(P.uni?'开':'关'),'','go(\'uni\','+(P.uni?0:1)+')');
  b+=btn(260,3,60,14,'预览×'+P.z,'','go(\'z\','+(P.z>=4?1:P.z+1)+')');
  document.getElementById('bar').innerHTML=b;
  document.getElementById('scr').style.width=px(L.cw)+'px';
  document.getElementById('scr').style.height=px(L.ch)+'px';
  var tag=txt(3,2,'画布 '+L.cw+'×'+L.ch+' (factor '+L.f+')','color:#666');
  // 两类页面统一 = 画布构图, 裸挂 (无浮窗外壳)
  document.getElementById('scr').innerHTML=tag+pageBuilder(L,Y);
  document.getElementById('cap').innerHTML=
    '输入 窗口 '+P.rw+'×'+P.rh+' · 缩放 '+(P.gs===0?'自动':P.gs)+' · Unicode '+(P.uni?'开':'关')+' → factor '+L.f+' → 画布 '+L.cw+'×'+L.ch+
    (L.kind==='list'
      ? ' ｜ 构图 '+L.winW+'×'+L.winH+' @ ('+L.x+','+L.y+') ｜ 行卡 '+L.rows+' 行(16 节距) × '+L.winW+'px 宽'
      : L.kind==='inv'
      ? ' ｜ 构图 '+L.winW+'×'+L.winH+' @ ('+L.x+','+L.y+') ｜ 物品格 '+L.cols+' 列 × '+L.rows+' 行 + 背包'
      : L.kind==='set'
      ? ' ｜ 设置面板 '+L.winW+'×'+L.winH+' @ ('+L.x+','+L.y+') ｜ '+L.rows+' 行, 无物品栏'
      : ' ｜ 构图 '+L.winW+'×'+L.winH+' @ ('+L.x+','+L.y+') ｜ 网格 '+L.cols+' 列 × '+L.rows+' 行 · 合成/拆解面板常驻')+
    '<br>画布律: factor 循环受 320×240 下限卡档 — 小窗高档顶不上去(854×480 默认窗手设 3 仍=2 档→画布 427×240)'+
    ' · Unicode(中文语言或强制Unicode字体)奇数档强制-1: 全屏 1080p 中文"大(3)"=2 档(960×540), 非 Unicode 才是真 3 档(640×360)'+
    ' · 网格 9..120 列/3..60 行为放宽提案(现源码 clamp 3..10 行/9 列固定)'+(L.warn?' ⚠ '+L.warn:'');
  if(L.warn) document.title='OVERFLOW '+document.title;
}
