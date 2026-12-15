// 轮椅Mod 终端原型 · 共用脚本。全部常量照抄 GuiStoragePage.java, 每条注明出处行号。
// 1 GUI px = Z CSS px (URL ?z=N, 默认 2 = 游戏内 GUI 缩放 2)。无自适应公式, 档位坐标写死于 TIERS。
var Z = +((location.search.match(/z=(\d)/)||[,2])[1]);
document.documentElement.style.setProperty('--z', Z);
function px(v){ return v*Z; }
function abs(x,y,w,h){ return 'position:absolute;left:'+px(x)+'px;top:'+px(y)+'px;'+(w!==undefined?'width:'+px(w)+'px;':'')+(h!==undefined?'height:'+px(h)+'px;':''); }
function div(x,y,w,h,inner,extra){ return '<div style="'+abs(x,y,w,h)+(extra||'')+'">'+(inner||'')+'</div>'; }
function at(x,y,inner){ return div(x,y,undefined,undefined,inner); }

// GuiStoragePage.java:53-70 常量
var FRAME=3, RAIL_X=3, SEP_X=31, SEP_W=4, PANEL_X=35;
var SEARCH_X=43, SEARCH_Y=6, SEARCH_W=129, SEARCH_H=12;
var SORT_X=172, SORT_Y=6, SORT_W=24, SORT_H=12, SORTD_X=196, SORTD_W=12;   // 排序钮紧贴搜索框右缘 (172), ▲ 右缘 208 离边框 3
var TYPE_X=43, NBT_X=91, LBL_Y=20, TYPE_W=45, NBT_W=60, LBL_H=12;
var CAT_LINE_Y=34, GRID_X=43, GRID_Y=39, COLS=9;
var SB_X=205, SB_W=6, SB_Y=39, KNOB_W=6, KNOB_H=24;   // 源码 203/8 会压第 9 列 (187..205); 改 205/6 扁平滚动条
var CHIP1_X=98, CHIP2_X=126, CHIP_W=24, CHIP_H=12;
var MAT_X=52, ARROW_X=112, RESULT_X=151, DECON_IN_X=70, DOUT_X=142;
var NAVL_X=112, NAVR_X=124, NAV_W=12, NAV_H=10;
var INV_X=43;
// 竖条: L368 tab y=6+i*17 (pitch 17), L369 pinned py=ySize-36 pitch 17; drawRailTab 26×15
var RAIL_TAB_Y=6, RAIL_PITCH=17, RAIL_W=26, RAIL_H=15, PIN_PY=36;

// 三档写死坐标 (GUI px)。推导: 背包块 hotY/invY/invLineY, 带区 bandTop=invLineY-59, chips=bandTop-13, 矩阵=bandTop+3, 箭头=bandTop+21
// 网格 sbH = chipY-2-GRID_Y, gridRows = (sbH-16)/18+1; 列表 listH = invLineY-5-LIST_Y
// 快捷栏间距 58 (vanilla 背包 4px 间隙); ySize = hotY+18+3 (底 pad 3, 边框画在内部不占)
var TIERS = {
  S: { name:'小 · 画布 240', ySize:231, invLineY:147, invY:152, hotY:210, bandTop:0,   chipY:0,   matY:0,   arrowY:0,   gridRows:6,  sbH:106, listY:39, listH:103, listRows:4,  noBand:1 },
  M: { name:'中 · 画布 360', ySize:339, invLineY:255, invY:260, hotY:318, bandTop:196, chipY:183, matY:199, arrowY:217, gridRows:8,  sbH:142, listY:39, listH:211, listRows:8 },
  L: { name:'大 · 画布 540', ySize:375, invLineY:291, invY:296, hotY:354, bandTop:232, chipY:219, matY:235, arrowY:253, gridRows:10, sbH:178, listY:39, listH:247, listRows:10 },
};
var TIER = TIERS[(location.search.match(/t=([SML])/)||[,'M'])[1]] || TIERS.M;
var Q = 't='+((location.search.match(/t=([SML])/)||[,'M'])[1])+'&z='+Z;

// ---------- vanilla 元素 ----------
// slotRect(x,y): 16×16 anchor, bevel 向外 → footprint 18×18 起点为 (x-1,y-1)
function slot(x,y){ return '<div class="slot" style="'+abs(x-1,y-1)+'"></div>'; }
function slots(x,y,n,cols){ cols=cols||9; var h=''; for(var i=0;i<n;i++) h+=slot(x+(i%cols)*18, y+Math.floor(i/cols)*18); return h; }
function btn(x,y,w,h,txt,cls,onclick){ return '<div class="btn'+(cls?' '+cls:'')+'" style="'+abs(x,y,w,h)+'line-height:'+px(h-2)+'px;font-size:'+px(8)+'px"'+(onclick?' onclick="'+onclick+'"':'')+'>'+txt+'</div>'; }
function txt(x,y,s){ return '<div class="t" style="'+abs(x,y)+'">'+s+'</div>'; }
function rule(x,y,w){ return div(x,y,w,2,'','background:#999'); }
function arrow(x,y){ return '<div class="arrow" style="'+abs(x,y,24,16)+'"><div class="base"></div></div>'; }
// drawScrollbar L626-637: 凹槽 (底 #8b8b8b + bevel 2 内凹) + 滑块 #c6c6c6 bevel 1; knob ky=y+2+(track-KNOB_H)*scroll
function vbar(y,h,scrollRatio){ var track=h-4, ky=y+2+Math.round((track-KNOB_H)*scrollRatio);
  return div(SB_X,y,SB_W,h,'','background:#8b8b8b;border:'+px(1)+'px solid;border-color:#373737 #fff #fff #373737')+
         div(SB_X+1,ky,KNOB_W-2,KNOB_H,'','background:#c6c6c6;border:'+px(1)+'px solid;border-color:#fff #555 #555 #fff'); }
function R(t,w,cls){ return {t:t,w:w,cls:cls}; }
// 行卡 156×22 pitch 24; 右钮从 156 往左排 (间距 2); 状态方块 (2,5) 8×8; l1 (13,2) l2 (13,12)
function row(i,st,l1,l2,right){ var r='', x=160;
  if(right) for(var k=0;k<right.length;k++){ x-=right[k].w; r+=btn(x,4,right[k].w,12,right[k].t,right[k].cls); x-=2; }
  return '<div class="row" style="'+abs(0,i*24,160,22)+'background:rgba(0,0,0,.14);border:'+px(1)+'px solid #9a9a9a">'+
    div(2,5,8,8,'','background:'+st+';border:'+px(1)+'px solid #030303')+
    '<div class="l1" style="'+abs(13,2,123)+'">'+l1+'</div><div class="l2" style="'+abs(13,12,123)+'">'+l2+'</div>'+r+'</div>'; }

// ---------- 竖条 ----------
var TABS = [
  {id:'storage',t:'存储',n:'存储 · 合成 / 拆解'}, {id:'ench',t:'附魔',n:'附魔库'},
  {id:'farm',t:'农场',n:'虚拟农场'}, {id:'ranch',t:'牧场',n:'虚拟牧场'}, {id:'spawner',t:'刷怪塔',n:'虚拟刷怪塔'},
  {id:'energy',t:'能源',n:'能源管理'}, {id:'accel',t:'加速',n:'区域 / 生物加速'}, {id:'mobs',t:'生物',n:'生物库'},
];
var PINNED = [ {id:'staff',t:'手杖',n:'手杖五态'}, {id:'settings',t:'设置',n:'设置'} ];
function tab(b,x,y,on){ return '<div class="btn'+(on?' on':'')+'" style="'+abs(x,y,RAIL_W,RAIL_H)+'line-height:'+px(RAIL_H-2)+'px;font-size:'+px(8)+'px" onclick="location.href=\''+b.id+'.html?'+Q+'\'">'+b.t+'</div>'; }
function rail(cur){ var T=TIER, h='', y=RAIL_TAB_Y;
  TABS.forEach(function(b){ h+=tab(b,RAIL_X+1,y,b.id===cur); y+=RAIL_PITCH; });
  y=T.ySize-PIN_PY; PINNED.forEach(function(b){ h+=tab(b,RAIL_X+1,y,b.id===cur); y+=RAIL_PITCH; });
  return h; }

// ---------- 窗口 (drawGuiContainerBackgroundLayer L362-369 逐行) ----------
// 页面代码用窗口坐标 (guiLeft/guiTop = 0,0)
function win(cur,page){ var T=TIER, yS=T.ySize;
  var h='<div class="win" style="'+abs(0,0,214,yS)+'">';
  h+=div(RAIL_X,FRAME,SEP_X-RAIL_X,yS-2*FRAME,'','background:#8b8b8b');   // L365 竖条底
  h+=div(SEP_X,FRAME,SEP_W,yS-2*FRAME,'','background:#999');             // L366 分隔
  h+=rail(cur);
  h+=page;
  // L366 bevel(x,y,xSize,ySize,3): 左/上 #fff 右/下 #555, 画在内部
  h+=div(0,0,214,FRAME,'','background:#fff')+div(0,0,FRAME,yS,'','background:#fff');
  h+=div(0,yS-FRAME,214,FRAME,'','background:#555')+div(214-FRAME,0,FRAME,yS,'','background:#555');
  return h+'</div>';
}
// 背包块: 3 行 (invY) + 快捷栏 (hotY) = invY+54
function inv(){ var T=TIER; return slots(INV_X,T.invY,27)+slots(INV_X,T.hotY,9); }
// 列表页: 标题 Y6, rule Y20 (PANEL_X..211), 列表 listY..listY+listH, 滚动条, 背包
// 列表页: 头部行 Y6 (标题/数据, 可空) + rule Y20 + 列表 listY..listY+listH + 滚动条 + 背包
function listPage(title,rows,extra){ var T=TIER;
  return (title?txt(SEARCH_X,6,title):'')+(extra||'')+div(PANEL_X,20,214-FRAME-PANEL_X,2,'','background:#999')+
    '<div style="'+abs(SEARCH_X,T.listY,160,T.listH)+'overflow:hidden"><div style="position:relative">'+rows.join('')+'</div></div>'+
    vbar(T.listY-1,T.listH+2,0)+inv();
}
function render(id,page){ document.getElementById('root').innerHTML=win(id,page); var c=document.querySelector('.cap'); if(c) c.style.top=(18+px(TIER.ySize)+12)+'px'; }
