const models=new Set(['filter', 'sort', 'search', 'refresh', 'sell', 'mine', 'bids', 'pickup', 'history', 'shop', 'admin', 'back', 'home', 'server', 'confirm', 'cancel', 'all', 'blocks', 'gear', 'food', 'mineral', 'magic', 'inventory', 'publish', 'price', 'quantity', 'reset', 'buy', 'bid', 'withdraw', 'remove', 'alerts']);
// HotcocoMarket · 木色小铺 A 主题。功能图标按 16×16 绘制。
// Node 24，无外部依赖。运行 node tools/build-theme.cjs 生成 build/theme 资源包目录。
const fs = require('node:fs'), path = require('node:path'), z = require('node:zlib');
const root = path.resolve(__dirname, '..'), pack = path.join(root, 'build', 'theme');
const write = (file,data) => { fs.mkdirSync(path.dirname(file),{recursive:true});fs.writeFileSync(file,data) };
function num(n){const out=Buffer.alloc(4);out.writeUInt32BE(n);return out}
function chunk(name,data) {
  const content=Buffer.concat([Buffer.from(name),data]);
  return Buffer.concat([num(data.length),content,num(z.crc32(content))])
}
function png(data){
  let pixels=Buffer.alloc(16*65);
  data.forEach((row,y)=>row.forEach((v,x)=>{if(v) pixels.writeUInt32BE(parseInt(v+'ff',16),y*65+1+x*4)}));
  return Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),chunk('IHDR',Buffer.concat([num(16),num(16),Buffer.from([8,6,0,0,0])])),
    chunk('IDAT',z.deflateSync(pixels,{level:9})),chunk('IEND',Buffer.alloc(0))]);
}
const colors = {
  k:'2c2028',j:'483039',b:'743e2c',w:'aa6038',o:'d58b47',h:'f6b759',
  g:'ed9e24',y:'ffd34f',l:'ffeb95',c:'f9d39c',p:'fff0cc',f:'fffcef',
  d:'123e42',t:'16655d',e:'26897a',a:'4bb796',m:'87e0ba',i:'c2ffe0',
  n:'23354a',s:'406079',v:'6b90a4',x:'a1c6cf',u:'e2f9ed',
  r:'8c3138',q:'c3463d',z:'fa7851',R:'ffae78',G:'558142',L:'a4c65a',
  V:'604371',P:'9460a1',M:'d59ad3',F:'f6d1ec',A:'51c3dc',B:'3184ac',C:'a0f1f2'
};
let group,canvas;
const registry=[];
function dot(x,y,c){
  if (x<0||x>=16||y<0||y>=16||!Number.isInteger(x+y)) throw Error('bad pixel '+x+','+y);
  if(c==='.')return;
  if(c==='-')canvas[y][x]=null;
  else if(!colors[c])throw Error('bad colour '+c);
  else canvas[y][x]=colors[c];
}
function box(x,y,X,Y,c){for(let a=x;a<=X;a++)for(let b=y;b<=Y;b++)dot(a,b,c)}
function cut(x,y,X,Y,c){box(x+1,y,X-1,Y,c);box(x,y+1,X,Y-1,c)}
function line(x,y,X,Y,c,w=1){
  const n=Math.max(Math.abs(X-x),Math.abs(Y-y),1);
  for(let i=0;i<=n;i++){let a=Math.round(x+i*(X-x)/n),b=Math.round(y+i*(Y-y)/n);box(a,b,a+w-1,b+w-1,c)}
}
function stamp(x,y,...rows){rows.forEach((row,b)=>[...row].forEach((c,a)=>dot(x+a,y+b,c)))}
function card(x,y,X,Y,base='p',shade='c',shine='f'){
  cut(x,y,X,Y,base);box(x+1,y,X-1,y,shine);box(x+1,Y,X-1,Y,shade);box(X,y+1,X,Y-1,shade);
}
function outline(){
  let before=canvas.map(row=>[...row]);
  for(let y=0;y<16;y++)for(let x=0;x<16;x++)
    if(!before[y][x]&&(before[y-1]?.[x]||before[y+1]?.[x]||before[y][x-1]||before[y][x+1])) dot(x,y,'k');
}
function overlay(draw) {
  const base = canvas;
  canvas=Array.from({length:16},()=>Array(16).fill(null));
  draw();
  outline();
  canvas.forEach((row,y)=>row.forEach((v,x)=>{if(v)base[y][x]=v}));
  canvas=base;
}
function reverse(){canvas.forEach(row=>row.reverse())}
function icon(id,symbol,label,draw){
  if(registry.some(r=>r.symbol===symbol||r.id===id))throw Error('duplicate '+id+' '+symbol);
  if([...symbol].length!==1 || symbol==='◆')throw Error('symbol '+symbol);
  canvas=Array.from({length:16},()=>Array(16).fill(null));
  draw();outline();
  const size=canvas.flat().filter(Boolean).length;
  if(size<30||size>245)throw Error(id+' area '+size);
  const data=png(canvas);
  if(!models.has(id))return;
  const model='hotcoco_market:item/'+id;
  write(path.join(pack,'assets/hotcoco_market/textures/item',id+'.png'),data);
  write(path.join(pack,'assets/hotcoco_market/items',id+'.json'),JSON.stringify({model:{type:'minecraft:model',model}}));
  write(path.join(pack,'assets/hotcoco_market/models/item',id+'.json'),JSON.stringify({parent:'minecraft:item/generated',textures:{layer0:model}}));
  registry.push({id,symbol,label,group,number:String(registry.length+1).padStart(2,'0')});
}
function coin(x,y){
  stamp(x,y,'..lyy..','.lfyyg.','yfyylgg','yyylhgg','yylhggw','.ghggw.','..www..')
}
function faces(x,y,c='a'){
  stamp(x,y,'.cc.','cppc','cccc','.ww.');box(x,y+4,x+3,y+5,c);dot(x+1,y+4,'p');dot(x+3,y+5,'t')
}
function check(x,y,color='a'){
  for(let j=0;j<5;j++)box(x+2+j,y+4-j,x+3+j,y+5-j,color);
  for(let j=0;j<3;j++)box(x+j,y+2+j,x+j+1,y+3+j,color)
}
function cross(x,y,color='z'){line(x,y,x+5,y+5,color,2);line(x,y+5,x+5,y,color,2)}
function plus(x,y,c='m'){box(x+2,y,x+3,y+5,c);box(x,y+2,x+5,y+3,c)}
function arrow(x,y,c='m',up=true){
  const rows=['...XX...','..XXXX..','.XXXXXX.','XXXXXXXX','...XX...','...XX...','...XX...'];
  stamp(x,y,...(up?rows:rows.reverse()).map(s=>s.replaceAll('X',c)))
}
function star(x,y,c='y'){stamp(x,y,...['..X..','.XXX.','XXXXX','.XXX.','..X..'].map(s=>s.replaceAll('X',c)))}
function parcel(){
  stamp(2,2,'..hhhccchhh.','.hhhccchhhow','hhhccchhhoow','hhppphhhooww',
    'ooooooooowww','hhhooohoowww','hhhooooowwww','hhoooooowwwb','hooooooowwwb','oooooooowwwb','ooowwwwwwbb.','wwwwwwwwbb..')
}
function sheet(){card(3,2,12,14);box(4,3,4,12,'f');box(5,4,10,4,'w');box(5,6,10,6,'o');box(5,8,8,8,'o')}
function clock(){
  stamp(2,2,'....yyyy....','..ylgggggy..','.lybbppbbgg.','.gbppkkppbg.','ywpffkkpppbg','ygpppkkpppgg',
    'ygpkpkkkkpgw','ygpppppkkpgw','.gbppppppbg.','.ggbbppbbgw.','..wggggggw..','....wwww....')
}
function tag(base='p',light='f',trim='c'){
  for(let i=0;i<7;i++)box(7-i,2+i,13-i,7+i,trim);
  for(let i=0;i<7;i++)box(7-i,2+i,12-i,6+i,base);
  line(7,2,1,8,light);box(10,4,11,5,'k');dot(11,6,'o');dot(12,5,'o')
}
function sign(){
  box(2,1,3,8,'d');box(2,2,13,3,'t');box(2,2,12,2,'a');box(5,4,5,6,'y');box(11,4,11,6,'y');
  cut(2,6,14,13,'b');card(2,6,14,12,'o','w','h');box(3,10,13,10,'w');dot(4,8,'p');dot(12,8,'p')
}
function gem(x,y){
  stamp(x,y,'..iCCmm..','.iCmaeam.','iCmeaaaae','CCmaeeeet','.maeeteet','..aeett..','...ett...','....d....')
}
function seal(x,y){
  stamp(x,y,'.krrk.','krzzqr','rqRqqr','rqqzrr','.rrrb.','..b...')
}
function envelope(){
  card(1,3,14,12);line(1,5,7,9,'w');line(14,5,8,9,'w');line(1,11,5,8,'c');line(14,11,10,8,'c');box(7,3,8,12,'h')
}
function gear(){
  stamp(1,1,'.....xxxv.....','..xu.xuxv.vv..','.xuxxxxxvxxvv.','..xxxxvvvvvv..','..xxvnnnnvvv..','vuxvn....nvvvv',
    'xxxvn....nvvvs','xxvvn....nvvss','xvvvn....nvvss','..vvvnnnnvvs..','..vvvvvvvsss..','.vvsvvvvsssss.','..ss.vvss.ss..','.....vsss.....')
}
function roof(){
  stamp(1,1,'.........oo...','.....zz..wb...','....zzRq.ww...','...zzRqqqqq...','..zzRqqqqrqq..','.zzqqqqrrrrqq.','zqqrrrrrrrrrrq',
    '.rppffffppppr.','.cpttppppwppc.','.cpttpppwwbpc.','.cppppppwwbpc.','.cpttpppwgbpc.','.cpttpppwwbpc.','.cccccbbbbbcc.')
}
function store(){
  box(2,5,3,13,'b');box(12,5,13,13,'w');box(2,6,2,12,'o');box(12,6,12,12,'o');
  stamp(1,1,'..aaapppaaap..','.mmaaappaaapp.','.aaaapppeeppp.','aaaapppeeppppp','eeetpppeeeppcc','.tt.ccc.tt.cc.',
      '..............','......G..G....','..yy.zzzqqz...','.hgghqzqqrr...','hhhhhhhhhhhhhh','woooowooowooww','wohhwwohhwoowb','bbbbbbbbbbbbbb')
}
function spyglass(){
  stamp(1,1,'......lyygg...','.....lyyygyg..','....lydddddgg.','...lydCfffmtdg','...ygdCfaaaaeg','...ygdfaaammtg',
    '...ygdaaaammew','...wgdaaaametw','...bwgdteetdw.','..owbbgggggw..','.hob..wwww....','howb..........','owb...........','wb............')
}
group='市场首页';
icon('search','◎','搜索商品和商家',spyglass);
icon('guide','ℹ','市场指南',()=>{
  stamp(1,2,'.ffff...ffff..','ffpppf.fppppf.','tpppppccpppppt','tpmppacpggggpt','tpaeapcppppppt','tppeppcpaaappt',
    'tppGppcppppppt','tpGGGpcpaapppt','tccccpcpppccct','tteecceccceett','dddddddqqddddd','.......qz.....','.......q......')
});
icon('street','⚑','商铺街',store);
icon('filter','▽','分类筛选',()=>stamp(1,2,'.immmmmmmmmmm.','mttttttttttttm','taeeeeeeeeeeat','.immmmmmmmmmt.','..aiaaaaaeet..','...aiaaaeet...','....amaeet....','.....aeee.....','.....maet.....','.....maet.....','.....mat......','.....at.......'));
icon('server','⌂','返回主菜单',roof);
icon('center','☺','个人中心',()=>{
  card(1,3,14,13);card(5,1,10,4,'y','w','l');box(7,2,8,2,'b');box(2,6,7,11,'a');
  stamp(3,6,'.dd.','dddd','dddd','.dd.','dddd','dddd');box(9,6,12,6,'t');box(9,8,12,8,'e');box(9,10,11,10,'e')
});
icon('notice','🔔','提醒',()=>stamp(2,1,'.....yy.....','....gwwg....','...lyyyyg...','..lyfyyggw..','.lyfyyggggw.','.lyfyyggggw.',
 '.lyfyyggggw.','.lyyygggggw.','.yyggggggww.','lyyyyyyyyggw','ygggggggggww','wwwwwwwwwwww','....hggg....','.....ww.....'));
icon('refresh','⟳','刷新当前页',()=>stamp(1,2,'....immmm.....','..immmaaaaa.e.','.mmma..aaaaee.','.maa....aeeee.','ima.....eeeee.','aa............',
'............ee','.aaaaa.....aet','.aaaae....aeet','.aaeee..maeet.','.a.eeeeeeeet..','.....tttt.....'));
group='个人中心';
icon('profile','✎','个人资料',()=>{card(2,2,11,13);faces(4,4);box(4,11,8,11,'o');line(8,11,13,6,'b',2);line(8,10,13,5,'y',2);line(8,10,13,5,'l');box(12,5,13,6,'z');dot(7,12,'k')});
icon('sell','↑','上架物品',()=>{parcel();arrow(3,6,'d')});
icon('mine','⚐','我的在售',()=>{tag();line(3,9,7,9,'q');line(5,11,7,11,'q')});
icon('bids','⚔','我的竞拍',()=>{
  line(5,5,12,12,'b',3);line(4,5,12,13,'o');stamp(2,1,'...hwwb...','..hoywwb..','.hooylywb.','bwoylyygwb','bbhyyyggo.',
  '.hwhgggw..','..wboow...','...bww....');box(2,12,7,12,'h');box(1,13,9,14,'b');box(2,13,8,13,'o')
});
icon('pickup','⬇','领取箱',()=>stamp(1,3,'..hhhc...chhh.','.hpppcc.ccppph','hpppppwwpppphh','.oohhwwbbhhho.','..owbbbbbbwo..',
 '.cppwwbbwwppc.','pppchhhhhhcchh','hhhooccccoohhh','..ooohhhowww..','..oooohhowww..','..woohoowwwb..','...wwwwbbbw...'));
icon('history','☰','交易记录',()=>{card(2,2,13,14,'p','w','c');card(2,1,13,12,'q','r','z');box(3,1,4,12,'r');box(4,2,4,11,'z');box(2,4,4,5,'y');box(2,9,4,10,'y');box(10,2,12,3,'g');cut(8,5,14,9,'b');card(9,6,14,8,'g','w','y');dot(10,7,'f')});
icon('shop','〒','我的商铺',()=>{sign();box(6,8,10,8,'b');box(7,9,9,9,'w')});
icon('admin','⚙','市场管理',gear);

group='分类筛选';
icon('all','⊞','全部分类',()=>{for(let [x,y,c,s,h] of [[2,2,'a','t','m'],[9,2,'g','w','y'],[2,9,'z','r','R'],[9,9,'v','s','x']])card(x,y,x+4,y+4,c,s,h)});
icon('blocks','▤','建筑方块',()=>{
  box(1,3,14,12,'j');
  for(let [x,y,X] of [[1,3,6],[8,3,14],[1,7,3],[5,7,10],[12,7,14],[1,11,6],[8,11,14]]){
    box(x,y,X,y+2,'r');box(x,y,X,y,'R');box(x,y+1,X-1,y+1,'z');dot(X,y+1,'q')
  }
});
icon('gear','🛡','装备工具',()=>stamp(2,1,'...yyygg....','..lyyygyg...','.lymmmmmgw..','.ygmaaaagy..','lylmmmmmygg.',
 'yyyyyyyyyyg.','tbdddhhdddd.','tmpmdhhdppe.','taaudhhdmpt.','taeadggdaat.','daatdggdeet.','dtt.dddd.tt.','dtd..dd..dt.','dd........d.'));
icon('food','🍖','食物农产',()=>{
  stamp(2,1,'......w.GLL.','.....wbLGG..','....GbbGG...','..zz.qrzqq..','.zRRzqqqzzq.','zRfRzqzzzzqq','zRfzqqzzzqqq','zzzzqqqqqqqr',
  'zzzzqqqqqqrr','qzzzqqqqqqrr','qqzqqqqqqrrr','.qqqqqqqrrr.','.rqqqrrqrrr.','..rrr..rrr..')
});
icon('mineral','⛏','矿物材料',()=>{
  stamp(1,3,'...iuuuuuu....','..iuCCCCCma...','.ixACmmmaaet..','uCCmiiimaaeeet','xmmCCmmmaaeeet','..amCmamaeet..',
  '...amCmaett...','....amaett....','.....aaet.....','......et......')
});
icon('magic','⚗','附魔药水',()=>{
  stamp(2,1,'....hhho....','...wwwbbb...','....uxxs....','....fxxs....','....fxxs....','...uxxxxs...','..uxPPPxxs..','.ufMPPPPMvs.','uxfMMPMPPPvv','ufMMMPPPPVVs','uMPPPPMPVVVs','.xPPVVVVVVs.','.vxvvvvvvss.','...xvvvss...');star(10,2,'y')
});
icon('other','♣','其他物品',()=>stamp(2,2,'.Rzqq..oohh.','..zhhyyhhh..','...wwwwww...','..hccccccw..','.hccppphhhw.','hcccooohhhww','hccowowohhww','hccowoowohwb','hhooooohowwb','ohhhohhhwwwb','.owwwwwwwbb.','..bbbbbbbb..'));
icon('all_sales','∞','全部在售',()=>{
  card(1,1,8,10,'a','t','m');box(2,3,6,3,'p');box(2,5,5,5,'i');outline();
  card(5,4,13,14);box(7,7,11,7,'b');box(7,9,11,9,'o');box(7,11,9,11,'o');box(11,12,12,13,'g')
});
icon('fixed','¤','一口价',()=>{tag('a','m','t');box(8,7,9,8,'e');box(4,8,8,8,'f');box(4,10,8,10,'f')});
icon('auction','⌛','拍卖中',()=>stamp(2,1,'hhhhhhhhhhhh','wwwwwwwwwwww','.duxxxxxxsd.','.duyyyyygsd.','..uxyyggss..','...uxygss...','....yxss....','....xgss....','...uxggss...','..uxygggss..','.duyygyggsd.','.dyyyygggsd.','hhhhhhhhhhhh','wwwwwwwwwwww'));
icon('sort','⇵','排序设置',()=>{
  stamp(1,2,'...m..........','..mmm.........','.mimma........','imimmma.......','..mae....ggg..','..mae....yyg..','..mae....yyg..','..aee....yyg..','..eet....yyg..','.......lyyyygg','........yyggg.','.........ggg..','..........w...')
});
icon('reset','↺','重置筛选',()=>{
  stamp(1,2,'..yy..........','.yyl...yyyg...','yylllyyyyyggg.','yyyyyyyyyygggg','.yyy.......ggg','..yy.......hgw','...........ggw','..h........ggw','..gg......ggw.','...ggggggggw..','....wggggww...','.....wwwww....')
});
group='售卖与竞拍';
icon('quantity','№','出售数量',()=>{box(1,9,14,13,'b');box(1,9,14,9,'h');box(1,10,7,12,'o');box(4,9,5,12,'c');box(9,10,14,12,'w');box(11,9,12,12,'h');card(4,2,11,7,'o','w','h');box(7,2,8,5,'p')});
icon('price','$','整份售价',()=>{coin(1,7);coin(7,7);coin(5,1);dot(6,2,'f')});
icon('start_price','⚖','起拍总价',()=>{coin(2,6);coin(7,7);overlay(()=>{arrow(5,1,'m')})});
icon('method','⇄','出售方式',()=>{
 stamp(1,3,'........yy....','........yyy...','....yyyyyyyy..','....ggggggggg.','........ggg...','....ma..gg....','...mma........','..mimmmmmmm...','.maaaaaaaaa...','..eee.........','...et.........','....t.........')
});
icon('duration','⌚','拍卖时长',clock);
function pencil(){line(2,11,11,2,'b',3);line(3,10,11,2,'h',3);line(3,10,11,2,'y');box(1,13,3,14,'c');dot(1,14,'k');line(9,4,11,6,'x',2);line(11,2,13,4,'q',2);line(11,2,13,4,'z')}
icon('minutes','✐','输入拍卖时长',()=>{card(1,2,10,13);box(3,4,7,4,'v');box(3,6,6,6,'v');box(3,8,5,8,'v');line(6,12,13,5,'b',2);line(6,11,12,5,'g',2);line(6,11,12,5,'y');dot(5,13,'b');box(12,5,13,6,'z')});
icon('publish','⏏','核对并上架',()=>{card(2,2,13,14,'h','b','o');card(3,3,12,13);card(5,1,10,4,'v','s','x');check(4,6,'t')});
icon('seller','☞','查看卖家',()=>{faces(4,2);cut(2,7,10,12,'a');box(3,8,6,9,'m');overlay(()=>{coin(8,8)})});
icon('timed','⏳','限时拍卖',()=>{clock();box(7,1,9,2,'b');box(6,1,10,1,'y');line(2,4,4,2,'z');line(11,2,13,4,'z')});
icon('change','↕','调整总价',()=>{coin(1,5);stamp(10,2,'..m..','.mmm.','mmmmm','..a..','..a..','..a..','..h..','..g..','..g..','yyyyy','.ggg.','..w..')});
icon('withdraw','↓','下架',()=>{parcel();arrow(3,6,'r',false)});
icon('bid','⚡','参与竞拍',()=>{cut(3,1,12,10,'w');card(4,1,11,9,'z','q','R');box(7,10,8,14,'h');box(8,10,8,14,'b');stamp(5,3,'...pp.','..pp..','.ppppp','...pp.','..pp..','.p....')});
function cart(){
 stamp(1,3,'oh............','.ww...........','..wmmmmmmmmmm.','..tmaaaaaaaet.','...tmatatatet.','...taaaaaaet..','....eeeeeee...','....b.........','....wwwwwww...','....vv...vv...','....ss...ss...')
}
icon('buy','✔','整份购买',cart);
icon('remove','⛨','管理下架',()=>{
 stamp(2,1,'.....xx.....','...uxxvvv...','uxuxxvvvssvs','uxxvvvvsvvss','uxvrrzzrrvss','uxvrrzzrrvss','uxvrrqqrrvss','uxvrrrrrrvss',
 '.xvrzzzzrvss','.xvrrrrrrvs.','..xvvvvvss..','...vvvvss...','....vvss....','.....ss.....')
});
icon('expired','∅','空列表',()=>{card(1,3,14,12,'v','s','x');cut(2,4,13,10,'n');box(4,7,11,8,'x')});
icon('history_search','⌕','搜索交易',()=>{sheet();overlay(()=>{stamp(6,6,'.hyyh...','hyCCyg..','yCfCCg..','ymCCeg..','gymegw..','.ggggww.','.....wwb','......bb')})});


group='商铺与成员';
icon('shop_search','⊙','搜索商铺',()=>{card(1,2,12,11,'o','b','h');stamp(1,2,'aaappaappaap','eeeppeeppppe','tttccttcccct');box(2,6,11,9,'j');stamp(6,6,'.yyy....','yffCy...','yCaay...','ymaay...','.yyyow..','....bww.','.....bww','......bb')});
icon('invite','✉','合作邀请',()=>{envelope();seal(5,5)});
icon('create','＋','创建商铺',()=>{store();cut(7,7,14,14,'d');plus(8,8,'i')});
icon('members','♟','经营成员',()=>{
  faces(2,3,'v');faces(10,3,'z');outline();stamp(4,4,'..wwww..','.ohhhhwb','.occccwb','.pcpppcw','..ccccb.','..wwww..','.amtpta.','immtptaa','maatptae','aaatttee','eeeeeeet')
});
icon('rename','✍','更改店名',()=>{card(1,5,13,12,'h','w','c');box(2,8,6,8,'b');box(2,10,5,10,'w');line(7,9,13,3,'b',2);line(7,8,13,2,'y',2);box(12,2,14,3,'z');dot(6,10,'k')});
icon('bio','¶','店铺简介',()=>{sheet();box(2,2,12,2,'c');box(2,1,12,1,'p');box(2,12,13,13,'w');box(2,12,13,12,'h');box(9,9,11,12,'r');dot(10,10,'q');dot(11,13,'r');dot(9,13,'r')});
icon('decorate','✿','更换招牌',()=>{stamp(1,2,'....hcccc.....','..hpppppccwh..','.hplppppqppow.','hppggppqzpppcw','pppggppppGppow','hcppppppGLpphw','hcVPPppppphhhw','hcpPPp..ooooo.',
  '.hcppc...bbb..','..hhphw.......','...wwwb.......');line(7,12,13,6,'b',2);line(7,12,13,6,'h');box(6,12,8,13,'a');box(5,13,7,14,'t')});
icon('invite_partner','☛','邀请合伙人',()=>{faces(4,2);cut(1,7,10,13,'a');box(2,8,3,10,'m');box(2,12,9,13,'t');overlay(()=>{plus(9,3,'y')})});
icon('close_shop','⛔','关闭商铺',()=>{sign();cut(4,4,12,13,'r');cross(5,5,'R')});
icon('cooperate','⚭','共同经营',()=>stamp(1,3,'....hhhh......','..aphppccppa..','.aapppppccpaa.','mmapppccppcaat','mmapccpccppaet','mmacccpcppcaet',
  '.ae.cccbccaet.','....bccccb....','.....bbwb.....','.......b......'));
icon('shop_card','⚓','商铺名片',()=>{card(2,3,13,13,'h','w','c');box(3,6,12,10,'t');stamp(1,2,'.maaappmaappm.','maaaappmaappma','aeeeeppeeeppee','.ttt.cc.tt.cc.');box(5,9,7,10,'y');box(8,8,10,10,'z')});
icon('member','☻','成员名片',()=>{stamp(3,1,'..ohhhww..','.whhhhhow.','.opccpcoo.','.wpdkpdkb.','.wpppcccb.','..cpcwcw..','...cwwc...','..axppxa..','.maaxxaae.','maaateaaee','maaattaeet','aaaayeeeet','aattgttttt','tttttttttt')});
group='个人偏好与说明';
icon('signature','✒','修改签名',pencil);
icon('expenses','↙','累计买入',()=>{card(2,3,13,12,'o','b','h');box(3,5,12,6,'b');box(9,7,14,10,'j');box(10,7,14,9,'w');dot(11,8,'y');overlay(()=>{arrow(2,1,'m',false)})});
icon('inventory','▦','物品概览',()=>{
  box(1,2,14,13,'b');box(2,3,13,12,'w');box(2,4,13,6,'j');box(2,9,13,11,'j');box(1,2,14,2,'h');box(1,7,14,7,'o');
  box(3,4,5,6,'g');box(7,3,9,6,'a');box(10,5,12,6,'z');box(4,9,8,11,'c');box(5,9,6,11,'w');box(10,9,12,11,'v')
});
icon('income','↗','累计售出',()=>{coin(1,8);coin(7,7);overlay(()=>{line(2,7,5,4,'m');line(5,4,7,6,'m');line(7,6,12,1,'a',2);box(9,1,13,2,'m');box(12,1,13,5,'a')})});
icon('permit','☏','允许合作邀请',()=>{envelope();cut(7,7,14,14,'d');check(7,8,'m')});
icon('alerts','钟','收款提醒',()=>{stamp(1,0,
 '......bb......','.....byyb.....','.....bggb.....','....bbbbbb....',
 '...byppyygb...','..byppyyyggb..','..bypywwwggb..','..bypywwwggb..',
 '..byyyyyyggb..','..byyyyyyggb..','.byyyyyyygggb.','bllllllllllllb',
 'bggggggggggggb','.bbbbbbbbbbbb.','.....bygb.....','......bb......')});
icon('help_sell','①','如何出售',()=>{sheet();arrow(7,6,'t');box(5,10,6,10,'w')});
icon('help_auction','②','拍卖规则',()=>{sheet();box(8,6,13,12,'w');box(9,7,12,11,'y');box(10,8,10,9,'d');box(10,9,11,9,'d')});
icon('help_pickup','③','安全领取',()=>{sheet();cut(7,9,14,14,'b');box(8,9,13,12,'o');box(10,9,11,11,'p')});
icon('help_coop','④','商铺合作',()=>{sheet();faces(7,8,'e');faces(11,7,'v')});
icon('help_input','⑤','输入和帮助',()=>{card(1,4,14,12,'v','s','x');for(let y of [6,8])for(let x of [2,5,8,11])box(x,y,x+1,y,'f');box(4,10,11,10,'u')});
icon('invite_card','✧','邀请详情',()=>{envelope();star(5,5,'y');box(7,7,8,7,'g')});
group='市场管理';
icon('status','☀','营业状态',()=>{card(1,2,14,12,'s','n','x');box(2,4,13,10,'d');stamp(2,4,'......m.....','.....mm.....','..i..i.a....','.i.a.i.a..mm','i..a.a..ma..','....a.......');box(6,13,9,13,'s');box(4,14,11,14,'v')});
icon('tax','%','新单税率',()=>{coin(1,1);coin(8,8);overlay(()=>{line(2,12,12,2,'m',2);line(3,13,13,3,'t')})});
icon('reload','⟲','重载设置',()=>{gear();box(5,5,10,10,'n');stamp(5,5,'.immm.','m...aa','a..eee','ea....','.eeee.','..tt..')});
icon('pause','⏸','暂停新交易',()=>{cut(2,2,13,13,'r');cut(2,2,12,12,'q');box(3,2,11,2,'z');box(5,5,6,10,'p');box(9,5,10,10,'p')});
icon('resume','▷','恢复营业',()=>{cut(2,2,13,13,'d');cut(2,2,12,12,'e');box(3,2,11,2,'m');stamp(6,4,'f....','ff...','ffp..','ffpp.','ffppp','ffpp.','ffp..','ff...','f....')});
icon('audit','⚠','异常核对',()=>{sheet();stamp(6,6,'....g....','...yyy...','...yky...','..yykyy..','..yykyy..','.yyyyyyy.','.yyykyyy.','yyyyyyyyy','wwwwwwwww')});
icon('moderate','☒','违规商品管理',()=>{tag();cross(4,6,'r')});
icon('rules','※','经营规则说明',()=>{card(2,2,13,13,'s','n','v');box(4,2,4,12,'x');box(7,4,11,4,'l');box(7,6,10,6,'y');box(7,8,11,8,'y');box(3,12,12,12,'c')});
icon('mode','⇔','计税方式',()=>{box(2,9,13,12,'s');box(1,12,14,13,'v');box(3,10,12,11,'n');line(6,8,10,3,'x',2);cut(9,1,14,6,'q');dot(10,2,'R');box(5,8,8,10,'h')});
icon('fixed_tax','⊡','固定税率',()=>{cut(4,1,11,9,'v');box(5,2,10,8,'x');box(6,3,9,7,'-');card(2,6,13,14,'g','w','y');box(7,9,8,12,'b');box(6,9,9,10,'j')});
icon('rate_base','⌊','浮动起点',()=>{box(1,12,14,13,'b');box(2,9,4,11,'a');box(6,6,8,11,'e');box(10,2,12,11,'t');box(2,9,4,9,'i');box(6,6,8,6,'m');box(10,2,12,2,'a')});
icon('rate_step','∑','每档增加',()=>{box(2,11,12,13,'b');box(2,10,5,11,'h');box(6,7,9,11,'o');box(10,4,13,12,'g');plus(1,1,'m')});
icon('rate_cap','⌈','浮动上限',()=>{box(1,2,14,4,'r');box(1,2,14,2,'z');arrow(4,6,'y')});
icon('sales','≡','每档成交笔数',()=>{card(2,2,13,13,'h','b','c');box(3,4,12,11,'n');for(let y of [5,7,9])box(3,y,12,y,'w');for(let [x,y] of [[4,5],[10,7],[7,9]])box(x,y-1,x+1,y+1,'y')});
icon('window','◷','统计时长',()=>{card(2,3,13,13);box(2,3,13,5,'q');box(4,1,5,4,'n');box(10,1,11,4,'n');for(let x of [4,7,10])for(let y of [7,10])box(x,y,x+1,y+1,x==7&&y==10?'q':'v')});
icon('create_fee','⊕','开店费',()=>{store();overlay(()=>{coin(8,8)})});
icon('rename_fee','✂','改名费',()=>{sign();overlay(()=>{coin(1,8)})});
icon('partners','☷','合伙人上限',()=>{card(1,3,14,12);faces(2,5,'v');faces(6,5,'a');faces(10,5,'q')});
icon('max_listings','▥','每人上架上限',()=>{for(let x of [2,8])for(let y of [3,9]){box(x,y,x+5,y+4,'w');box(x,y,x+4,y+3,'o');box(x+2,y,x+2,y+2,'p')}box(1,1,14,1,'q')});
icon('hours','◴','一口价保留小时',()=>{clock();overlay(()=>{card(1,9,7,14,'a','t','i');box(2,11,5,11,'p');dot(6,12,'t')})});
icon('auctions','⏻','允许发起新拍卖',()=>{cut(1,4,14,11,'t');cut(2,5,13,10,'a');cut(8,4,14,11,'d');card(9,5,13,10)});
icon('bid_step','∧','最低加价',()=>{coin(2,6);coin(6,8);overlay(()=>{plus(8,1,'m')})});



group='导航与确认';
function backArrow(){
 stamp(1,3,'....h.........','...hh.........','..hyh.........','.hlyhhhhhhh...','hlyyyyyyyghh..','wgggggggggwwh.',
   '.wggg.....bwoh','..wwg......bwh','...bw.......bw','....b.......b.')
}
function nextPage(){
 card(2,2,12,13);box(4,3,4,12,'h');stamp(6,4,'..m....','..am...','maaam..','maaaam.','teeeett','..eet..','..et...')
}
function skip(){
 stamp(2,3,'m.....m.....','mm....mm....','mam...mam...','maam..maam..','maaaa.maaaa.','aeeeeeaeettt','aeet..aeet..','aet...aet...','et....et....','t.....t.....')
}
icon('back','←','返回上一级',backArrow);
icon('home','✦','返回市场首页',()=>{stamp(2,1,'...hhhhh....','..hoppooh...','..wb..bww...','.hhbbbbbhy..','hccccccchhho','cbbbbbbbohow','cabmmmaaobow','camimmaaoaow','camaaaatowwb','caateeetowwb','catteetdowwb','caattatdwwwb','hhhooooowwwb','.wwwwwwwwwb.')});
icon('confirm','☑','确认执行',()=>{cut(2,2,13,13,'d');cut(2,2,12,12,'a');box(3,2,11,2,'m');check(4,5,'p')});
icon('cancel','✕','取消操作',()=>{cut(2,2,13,13,'r');cut(2,2,12,12,'q');box(3,2,11,2,'z');cross(4,4,'p')});
icon('previous','◀','上一页',()=>{nextPage();reverse()});
icon('next','▶','下一页',nextPage);
icon('prev_set','⏪','前一组',()=>{skip();reverse()});
icon('next_set','⏩','后一组',skip);
icon('choose_player','☜','搜索玩家',()=>{spyglass();faces(8,4,'e')});
icon('reconcile','☐','核对交接',()=>{sheet();overlay(()=>{tag('a','m','t');check(4,7,'p')})});
icon('retry','↻','重新入账',()=>{coin(2,2);coin(6,7);overlay(()=>{line(7,1,13,6,'m',2);box(9,6,14,7,'a');box(13,3,14,6,'a')})});
icon('waiting','☽','待接受成员',()=>{faces(3,3,'a');cut(1,9,9,13,'e');overlay(()=>{card(7,7,14,12);line(7,8,10,10,'o');line(10,10,14,8,'o')})});
icon('owner','♛','店主',()=>{faces(6,6,'q');box(4,11,11,13,'e');stamp(3,1,'g...yy...g','yh.lyyl.hy','gyyyyyyyyg','.gggzgggg.','.wwwbwwww.')});
icon('kick','⊖','移出成员',()=>{faces(4,3,'v');cut(2,8,10,13,'s');overlay(()=>box(8,6,14,7,'z'))});
group='商铺招牌';
function shield(bg,edge,detail){
 cut(2,2,13,11,edge);box(3,3,12,11,bg);box(3,12,12,12,edge);
 box(4,12,11,12,bg);box(5,13,10,13,edge);box(7,14,8,14,edge);box(1,1,14,1,'h');box(1,2,14,2,'w');dot(2,1,'p');dot(13,1,'p');detail()
}
icon('sign_barrel','♨','木桶招牌',()=>shield('d','t',()=>{card(5,4,10,11,'o','b','h');box(5,5,10,5,'x');box(5,9,10,9,'v');box(7,6,7,8,'w')}));
icon('sign_chest','⚿','箱子招牌',()=>shield('n','v',()=>{card(4,5,11,10,'o','b','h');box(4,7,11,7,'j');box(7,7,8,8,'y')}));
icon('sign_beehive','✤','蜂箱招牌',()=>shield('w','b',()=>stamp(4,4,'ii....ii','mm....mm','.yyddyyd','dyyddyyy','dykddyyk','.yyddyy.','..w..w..')));
icon('sign_bookshelf','▧','书架招牌',()=>shield('j','b',()=>{box(4,5,5,10,'z');box(6,4,7,10,'a');line(8,6,10,9,'p',2);box(4,11,11,11,'h');box(4,8,5,8,'p')}));
icon('sign_diamond','◇','宝石招牌',()=>shield('n','s',()=>gem(3,4)));
icon('sign_cake','❣','糕点招牌',()=>shield('r','q',()=>{box(4,7,11,10,'h');box(4,9,11,9,'p');box(4,6,11,7,'f');box(7,4,8,5,'z');dot(9,4,'L')}));
icon('sign_anvil','⚒','锻造招牌',()=>shield('j','s',()=>{box(3,4,12,5,'x');box(4,6,10,6,'v');box(6,7,9,9,'v');box(4,10,11,11,'x');dot(5,4,'f')}));
icon('sign_enchanting_table','✵','附魔招牌',()=>shield('V','P',()=>{star(5,4,'y');box(4,9,11,10,'F');box(7,10,8,11,'M');dot(11,4,'i')}));
icon('sign_pink_tulip','❀','花店招牌',()=>shield('d','t',()=>{box(7,7,8,11,'L');line(4,9,6,11,'a');line(9,11,11,9,'a');stamp(5,4,'F.MM.F','FMMMMF','FMMMMF','.MPPM.')}));
icon('sign_lantern','☼','灯笼招牌',()=>shield('n','v',()=>{cut(5,5,10,10,'g');box(6,4,9,4,'o');box(6,11,9,11,'o');box(6,6,9,9,'y');box(7,7,8,9,'p')}));
icon('sign_oak_sapling','♧','树苗招牌',()=>shield('t','d',()=>{box(7,5,8,11,'h');cut(4,4,11,8,'G');box(6,4,9,7,'L');box(5,5,7,6,'m');box(10,7,11,8,'a')}));
icon('sign_brewing_stand','⚕','酿造招牌',()=>shield('n','V',()=>{box(6,4,9,4,'h');box(7,5,8,8,'x');cut(5,7,10,11,'M');box(6,8,8,8,'f');box(6,10,9,10,'P')}));
const file=(name,data)=>write(path.join(pack,'assets/hotcoco_market',name),data)
const json=(name,data)=>file(name,JSON.stringify(data,null,2))
const createArt=(w,h,fn)=>{
 let pix=Buffer.alloc(h*(w*4+1))
 function rect(x,y,W,H,col) {
  let rgba=parseInt(col.length===6?col+'ff':col,16)
  for(let j=y;j<y+H;j++)for(let i=x;i<x+W;i++)
   if(i>=0&&i<w&&j>=0&&j<h)pix.writeUInt32BE(rgba,(w*4+1)*j+i*4+1)
 }
 fn(rect)
 return Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),chunk('IHDR',Buffer.concat([num(w),num(h),Buffer.from([8,6,0,0,0])])),chunk('IDAT',z.deflateSync(pix,{level:9})),chunk('IEND',Buffer.alloc(0))])
}
const providers=[{type:'space',advances:{'\ue001':-8,' ':0,'\ue002':-169}}]
for (let rows of [3,4,5,6]){
 const height=rows*18+23
 let image=createArt(176,height,(rect)=>{
  rect(0,0,176,height,'271913');rect(1,1,174,height-2,'835030')
  rect(2,2,172,height-4,'e0b270');rect(3,3,170,height-6,'42281c')
  rect(4,4,168,11,'ffe0a2')
  rect(5,5,166,9,'f3cc87')
  rect(5,16,166,height-20,'5d3623')
  for(let row=0;row<rows;row++){
   let y=17+row*18
   rect(5,y,166,17,'784629')
   for(let j=0;j<8;j++)rect(6+(row*43+j*13)%140,y+(j*7)%17,6+(j*11)%20,1,'884f30')
   for(let i=0;i<9;i++){
    let x=7+i*18
    if(row===0||row===rows-1||i===0||i===8)continue
    rect(x,y,18,18,'a46a36');rect(x,y,18,17,'301e18');rect(x+1,y+1,16,16,'513021')
    rect(x+1,y+2,16,15,'60402c');rect(x+2,y+15,14,2,'674631')
   }
  }
  for(let x of [2,171])for(let y of [2,height-5]){
   rect(x,y,3,3,'4a2e18');rect(x,y,2,2,'e4af50');rect(x,y,1,1,'ffe9a7')
  }
 })
 file('textures/gui/panel_'+rows+'.png',image)
 providers.push({type:"bitmap",file:'hotcoco_market:gui/panel_'+rows+'.png',ascent:13,height,chars:[String.fromCharCode(0xe000+rows)]})
}
json('font/panel.json',{providers})
for(const layer of ['background','frame']){
 const name='textures/gui/sprites/tooltip/wood_'+layer+'.png'
 const img=createArt(32,32,rect=>{
  if(layer==='background'){
   rect(4,4,24,24,'2a1b15fa');rect(6,6,20,20,'281a15fb')
  } else {
   for(let [o,col] of [[3,'1b100df0'],[4,'995e2e'],[5,'e6b262'],[6,'80502a']]){
    rect(o,o,32-2*o,1,col);rect(o,31-o,32-2*o,1,col)
    rect(o,o,1,32-2*o,col);rect(31-o,o,1,32-2*o,col)
   }
   for(let x of [4,25])for(let y of [4,25]){rect(x,y,3,3,'65391c');rect(x+1,y+1,1,1,'fff0ab')}
  }
 })
 file(name,img)
 json(name+'.mcmeta',{gui:{scaling:{type:'nine_slice',width:32,height:32,border:9,stretch_inner:true}}})
}
write(path.join(pack,'pack.mcmeta'),JSON.stringify({pack:{description:"HotcocoMarket 0.3.1 · 暖木交易所 / 26.3",min_format:[97,1],max_format:[97,1]}},null,2))
fs.copyFileSync(path.join(pack,'assets/hotcoco_market/textures/item/shop.png'),path.join(pack,'pack.png'))
for(const id of models)if(!fs.existsSync(path.join(pack,'assets/hotcoco_market/items',id+'.json')))throw Error(id)
console.log('PASS wood panels and model targets',models.size)
