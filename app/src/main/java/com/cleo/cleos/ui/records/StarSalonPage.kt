package com.cleo.cleos.ui.records

import android.annotation.SuppressLint
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import com.cleo.cleos.data.SereinPanel
import com.cleo.cleos.glass.*
import com.cleo.cleos.ui.common.*
import com.cleo.cleos.ui.theme.*
import kotlinx.coroutines.*
import org.json.JSONArray

private val houses = listOf("细雨座","天使座","蔷薇座","铃兰座","人鱼座","鸢尾座","甜点蛋糕座","暗夜玫瑰座")
private val skins = listOf("初雨","白教堂","粉洛可可","绿森林","蓝海洋","紫鸢尾","黄糖果","黑玫瑰")
private data class Astral(val entry:SereinPanel.Entry,val house:Int,val tags:List<String>,val rank:Int,val lit:Boolean,val branch:List<Int> = emptyList()) {
    val text = listOf(entry.title,entry.body,entry.date,entry.badge,houses[house],skins[house],tags.joinToString(" ")).joinToString(" ")
}
private fun mapStars(entries:List<SereinPanel.Entry>):Pair<List<Astral>,List<Pair<Int,String>>> {
    val list=entries.filter { it.id.isNotBlank() }.distinctBy { it.ref }.map { e ->
        val m=e.sections
        val tags=(listOfNotNull(m["tags"],m["tag"]).flatMap { it.split(',', '，',';','、','|') } + Regex("#([\\p{L}\\d_]+)").findAll(e.title+" "+e.body).map { it.groupValues[1] }).map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
        val key=m["constellation"]?:m["theme"].orEmpty()
        val named=houses.indices.firstOrNull { houses[it]==key || skins[it]==key || houses[it] in tags || skins[it] in tags }
        val id=named ?: mapOf("关系" to 1,"亲密" to 2,"生活" to 3,"技术" to 4,"内心" to 5,"项目" to 6)[e.badge] ?: if(listOf("夜晚","暗夜","黑玫瑰").any { it in tags }) 7 else 0
        Astral(e,id,tags,m["rank"]?.toIntOrNull()?.coerceIn(1,5)?:1,listOf("important","favorite").any { m[it] in listOf("1","true") })
    }
    val branches=list.flatMap { a -> a.tags.map { a.house to it } }.groupingBy { it }.eachCount().filterValues { it>=4 }.keys.sortedWith(compareBy({it.first},{it.second}))
    val map=branches.withIndex().associate { it.value to it.index }
    return list.map { a -> a.copy(branch=a.tags.mapNotNull { map[a.house to it] }) } to branches
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun StarSalonPage(bottomInset:Dp,exit:()->Unit,wall:()->Unit) {
    val ctx=LocalContext.current
    val panel=appContainer().sereinPanel
    val bg=LocalWallpaperBackdrop.current
    val density=LocalDensity.current
    val top=WindowInsets.statusBars.asPaddingValues().calculateTopPadding()+TopBarHeight
    val prefs=remember { ctx.getSharedPreferences("serein_star_marks",0) }
    var atlas by remember { mutableIntStateOf((SereinThemeStore.current(ctx)+1)%8) }
    val skin=atlas
    var observing by remember { mutableStateOf(false) }
    val ui=SereinUiThemes.of((skin+7)%8)
    val glass=ui.animatedGlass(LocalGlassPalette.current)
    var branch by remember { mutableIntStateOf(-1) }
    var stars by remember { mutableStateOf(emptyList<Astral>()) };var branches by remember { mutableStateOf(emptyList<Pair<Int,String>>()) }
    var web by remember { mutableStateOf<WebView?>(null) };var ready by remember { mutableStateOf(false) };var failed by remember { mutableStateOf(false) };var attempt by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf("") };var query by remember { mutableStateOf("") };var word by remember { mutableStateOf("") };var month by remember { mutableStateOf("") };var only by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf(emptySet<String>()) };var searching by remember { mutableStateOf(false) };var offline by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(-1) };var pending by remember { mutableIntStateOf(-1) };var open by remember { mutableStateOf(false) };var full by remember { mutableStateOf<SereinPanel.Entry?>(null) };var readError by remember { mutableStateOf(false) }
    var rev by remember { mutableIntStateOf(0) };var stamp by remember { mutableIntStateOf(0) };var loading by remember { mutableStateOf(true) };var error by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) };var bar by remember { mutableIntStateOf(with(density){56.dp.roundToPx()}) }
    val t=with(density){top.roundToPx()};val b=with(density){(bottomInset+10.dp).roundToPx()}+bar
    val ranks=remember { mutableStateMapOf<String,Int>() };val marks=remember { mutableStateMapOf<String,Boolean>() }
    fun rank(a:Astral)=ranks[a.entry.ref]?:a.rank
    fun lit(a:Astral)=(marks[a.entry.ref]?:false)||a.lit||rank(a)>=4
    fun js(cmd:String){if(ready)web?.evaluateJavascript("window.Stars?.$cmd",null)}
    fun clear(leave:Boolean=false){selected=-1;pending=-1;open=false;mode="";query="";month="";only=false;if(leave)observing=false;js("reset($leave)")}
    fun switch(id:Int,child:Int=-1){clear();atlas=(id+8)%8;branch=child}
    fun back(){when {open->open=false;selected>=0||pending>=0||mode!=""->clear();branch>=0->switch(atlas);observing->clear(true);else->exit()}}
    BackHandler { back() }
    LaunchedEffect(rev){loading=true;error=false
        try {val (list,groups)=withContext(Dispatchers.IO){mapStars(panel.scenes(limit=3000))};branches=groups;stars=list
            for(a in list){val k=a.entry.ref;ranks[k]=prefs.getInt("r:$k",a.rank);marks[k]=prefs.getBoolean("f:$k",false)}
        }catch(e:CancellationException){throw e}catch(_:Exception){error=true}finally{loading=false}}
    LaunchedEffect(query,mode){matches=emptySet();offline=false;searching=false;if(mode!="index"){word="";return@LaunchedEffect};delay(280);word=query.trim();if(word.isBlank())return@LaunchedEffect
        searching=true;try{matches=withContext(Dispatchers.IO){panel.recallEntries(word,40).map { it.ref.ifBlank { it.id } }.toSet()}}catch(e:CancellationException){throw e}catch(_:Exception){offline=true}finally{searching=false}}
    val months=remember(stars){stars.map { it.entry.date.take(7) }.filter { it.length==7 }.distinct()}
    val hits=remember(stars,word,matches,only,month,atlas,branch){stars.indices.filter { i->val a=stars[i];(!only||a.house==atlas&&(branch<0||branch in a.branch))&&a.entry.date.startsWith(month)&&(word.isEmpty()||a.text.contains(word,true)||a.entry.ref in matches) }}
    val hitSet=remember(hits){hits.toHashSet()}
    fun payload(i:Int,all:Boolean):JSONArray{val a=stars[i];return JSONArray().put(if(all)a.house else i).apply { if(all)put(if(branch in a.branch)branch else a.branch.firstOrNull()?:-1) }.put(rank(a)).put(lit(a)).put(i in hitSet)}
    fun locate(i:Int){val a=stars.getOrNull(i)?:return;mode="";month="";only=false;query="";atlas=a.house;branch=if(branch in a.branch)branch else a.branch.firstOrNull()?:-1;pending=i;selected=-1;open=false}
    LaunchedEffect(ready,web,stars,atlas,branch){if(ready){stamp++;val list=JSONArray();stars.indices.forEach { list.put(payload(it,true)) };js("data($stamp,$list,$atlas,$branch,$skin)")}}
    LaunchedEffect(ready,web,pending,stamp){if(ready&&pending>=0)js("select($pending)")}
    LaunchedEffect(ready,hitSet){if(ready){val changes=JSONArray();stars.indices.forEach { changes.put(payload(it,false)) };js("update($changes)")}}
    LaunchedEffect(size,t,b,ready){js("frameInsets($t,$b,${size.width},${size.height})")}
    LaunchedEffect(selected){full=null;readError=false;val e=stars.getOrNull(selected)?.entry?:return@LaunchedEffect
        try{full=withContext(Dispatchers.IO){panel.scene(e.ref)}}catch(x:CancellationException){throw x}catch(_:Exception){readError=true}}
    fun fail(){ready=false;if(attempt==0)attempt++ else failed=true}
    LaunchedEffect(web,ready){val w=web?:return@LaunchedEffect;if(!ready){delay(35000);if(web===w&&!ready)fail()}}
    fun message(title:String){val args=title.split(':');val n=args.getOrNull(1)?.toIntOrNull();val i=args.getOrNull(2)?.toIntOrNull()?:-1
        when(args[0]){"ready"->{observing=false;ready=true};"scope"->observing=true;"failed"->fail();"search","index"->mode="index";"next"->switch(atlas+1);"prev"->switch(atlas-1);"atlas"->if(n!=null)switch(n);"branch"->if(n!=null)switch(atlas,n);"star"->if(n==stamp)locate(i);"arrived"->if(n==stamp&&pending==i){selected=i;pending=-1}}}
    val onMessage by rememberUpdatedState<(String)->Unit> { message(it) }
    CompositionLocalProvider(LocalSereinUi provides ui,LocalGlassPalette provides glass){
        BoxWithConstraints(Modifier.fillMaxSize()){ 
            val safe=maxOf(140.dp,maxHeight-top-bottomInset-86.dp)
            if(!failed)key(attempt){val gen=attempt
                AndroidView(modifier=Modifier.fillMaxSize(),factory={context->WebView(context).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT);settings.apply{javaScriptEnabled=true;allowFileAccess=false;allowContentAccess=false;setSupportZoom(false);cacheMode=WebSettings.LOAD_NO_CACHE}
                    isVerticalScrollBarEnabled=false;isHorizontalScrollBarEnabled=false;overScrollMode=android.view.View.OVER_SCROLL_NEVER
                    webViewClient=StreetClient(context,"/index.html","stars.local","serein/stars")
                    webChromeClient=object:WebChromeClient(){override fun onReceivedTitle(view:WebView,title:String?){if(view===web&&gen==attempt&&!failed)onMessage(title.orEmpty())}}
                    web=this;var started=false
                    addOnLayoutChangeListener{_,l,y,r,h,_,_,_,_->if(r>l&&h>y&&web===this){size=IntSize(r-l,h-y);if(!started){started=true;val opt=if(gen>0)"&lite=1" else "";loadUrl("https://stars.local/index.html?theme=$skin&w=${r-l}&h=${h-y}&top=$t&bottom=$b$opt")}}}
                }},onRelease={if(web===it)web=null;it.webChromeClient=null;it.stopLoading();it.destroy()})}
            val count=remember(stars,atlas,branch){stars.count { it.house==atlas&&(branch<0||branch in it.branch) }}
            val status=when{failed->"天文台未加载 · 可打开记忆墙";!ready->"正在开启星穹…";error->"记忆读取失败 · 点刷新";loading->"正在读取记忆…";pending>=0->"正在靠近星点…";count==0->"${houses[atlas]} · 暂无记忆";observing->"观星 · ${branches.getOrNull(branch)?.second?:houses[atlas]} · $count 条";else->"${branches.getOrNull(branch)?.second?:houses[atlas]} · $count / ${stars.size}"}
            GlassTopBar(title="记忆·星",subtitle=status,backdrop=bg,leading={GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack,"返回",{back()},bg)},trailing={
                GlassIconButton(Icons.Rounded.Refresh,"重新读取",{clear();branch=-1;if(failed){failed=false;attempt++};rev++},bg,enabled=!loading)
                GlassIconButton(Icons.Rounded.Settings,"星穹主题",{clear();mode="theme"},bg)})
            if(!ready)GlassSurface(Modifier.align(Alignment.Center),shape=GlassShape.Rounded(20.dp),contentPadding=PaddingValues(15.dp)){Text(status,color=glass.content)}
            if(selected<0)Row(Modifier.align(Alignment.BottomCenter).padding(bottom=bottomInset+10.dp).onSizeChanged { bar=it.height }.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
                GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack,"上一星座",{switch(atlas-1)},bg)
                StudyButton(houses[atlas],Icons.Rounded.Star,bg){mode=if(mode=="houses")"" else "houses"}
                GlassIconButton(Icons.AutoMirrored.Rounded.ArrowForward,"下一星座",{switch(atlas+1)},bg)
                GlassIconButton(Icons.Rounded.Search,"星图抽屉",{mode=if(mode=="index")"" else "index"},bg)
                GlassIconButton(Icons.Rounded.Refresh,"复位",{clear(true);branch=-1},bg)
                StudyButton("记忆墙",Icons.Rounded.AutoStories,bg){wall()}}
            if(mode=="theme") BayThemeDialog((atlas+7)%8, { mode="" }, { switch((it+1)%8) }, star=true)
            if(mode=="index"||mode=="houses")GlassSurface(Modifier.align(Alignment.TopCenter).padding(top=top+8.dp,start=12.dp,end=12.dp).fillMaxWidth().heightIn(max=safe*.78f),shape=GlassShape.Rounded(22.dp),contentPadding=PaddingValues(12.dp)){
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){Text(when(mode){"houses"->"主星座与标签星团";else->"星图抽屉 · ${hits.size} 条"},color=glass.content);GlassIconButton(Icons.Rounded.Close,"关闭",{clear()},bg)}
                    if(mode=="index"){
                        GlassSearchField(query,{query=it},"标题、正文、日期、标签或星座","搜索记忆")
                        Row(Modifier.horizontalScroll(rememberScrollState())){StudyButton(if(only)"当前星域" else "全部星域",Icons.Rounded.Star,bg){only=!only};for(m in months)StudyButton(m,Icons.Rounded.DateRange,bg,active=m==month){month=if(month==m)"" else m}}
                        if(searching||offline)Text(if(offline)"正文召回不可用，仅显示本地索引" else "正在检索正文…",color=glass.contentSecondary,fontSize=12.sp)
                        key(word,month,only){LazyColumn(Modifier.fillMaxWidth().weight(1f,false)){items(hits,key={it}){i->val a=stars[i];Column(Modifier.fillMaxWidth().clickable(enabled=ready){locate(i)}.padding(9.dp)){Text(a.entry.title,color=glass.content,maxLines=2,fontSize=15.sp);Text("${a.entry.date} · ${houses[a.house]}  ${a.tags.joinToString(" · ")}",color=glass.contentSecondary,fontSize=12.sp,maxLines=2)}}}}
                    }else{
                        Row(Modifier.horizontalScroll(rememberScrollState())){for(i in houses.indices)StudyButton(houses[i],Icons.Rounded.Star,bg,active=i==atlas){switch(i)}}
                        if(mode=="houses")LazyColumn{item {Text("${houses[atlas]} · 全部",Modifier.fillMaxWidth().clickable{switch(atlas)}.padding(12.dp),color=glass.content)};items(branches.indices.filter { branches[it].first==atlas }){i->Text("${branches[i].second} · ${stars.count { i in it.branch }}",Modifier.fillMaxWidth().clickable{switch(atlas,i)}.padding(12.dp),color=glass.content)}}
                    }
                }}
            stars.getOrNull(selected)?.let { a->val e=a.entry;val k=e.ref;var rotation by remember(k){mutableFloatStateOf(0f)};val rise=remember(k){Animatable(.78f)};LaunchedEffect(k){rise.animateTo(1f,tween(330))}
                val ink=glass.content
                GlassSurface(Modifier.align(Alignment.BottomCenter).padding(bottom=bottomInset+18.dp,start=18.dp,end=18.dp).fillMaxWidth().heightIn(max=safe).graphicsLayer{rotationY=rotation;scaleX=rise.value;scaleY=rise.value;cameraDistance=22*density.density}.pointerInput(k){detectHorizontalDragGestures(onDragEnd={rotation=0f}){_,dx->rotation=(rotation+dx*.18f).coerceIn(-13f,13f)}},style=glass.card,shape=GlassShape.Rounded(24.dp),contentPadding=PaddingValues(16.dp)){
                    Column(Modifier.fillMaxWidth().animateContentSize(),verticalArrangement=Arrangement.spacedBy(7.dp)){
                        Column(Modifier.fillMaxWidth().clickable { open=!open }){Text(full?.title?:e.title,color=ink,fontSize=19.sp,maxLines=2);Text("${e.date} · ${houses[a.house]} · ${branches.getOrNull(branch)?.second?:e.badge}",color=glass.contentSecondary,fontSize=13.sp);Row(verticalAlignment=Alignment.CenterVertically){val tone=e.sections["mood_color"]?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }?:listOf(Color(0xff6585ab),Color(0xff958665),Color(0xffb46981),Color(0xff467965),Color(0xff386a8d),Color(0xff86689d),Color(0xffae6b32),Color(0xff722941))[a.house];Box(Modifier.size(11.dp).background(tone,RoundedCornerShape(50)));Text((a.tags.joinToString(" · ")+"  "+e.sections["mood"].orEmpty()+"  "+"★".repeat(rank(a))).trim(),Modifier.padding(start=6.dp),color=glass.contentSecondary,fontSize=13.sp,maxLines=2)}}
                        if(open)key(k){Text(full?.body?:if(readError)"正文未读取成功，可返回后重试" else "正在展开星图卷…",Modifier.heightIn(max=safe*.54f).verticalScroll(rememberScrollState()),color=ink,fontSize=16.sp,lineHeight=25.sp)}else Text("轻点展开星图卷",Modifier.fillMaxWidth().clickable { open=true }.padding(vertical=9.dp),color=ink)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            fun sync(){js("update([${payload(selected,false)}])")}
                            Text(if(marks[k]==true)"取消收藏" else "收藏",Modifier.clickable {val v=marks[k]!=true;marks[k]=v;prefs.edit().putBoolean("f:$k",v).apply();sync()}.padding(9.dp),color=ink)
                            Text("星等 ${rank(a)}",Modifier.clickable {val v=rank(a)%5+1;ranks[k]=v;prefs.edit().putInt("r:$k",v).apply();sync()}.padding(9.dp),color=ink)
                            Text("收起",Modifier.clickable {clear()}.padding(9.dp),color=ink)
                        }
                    }
                }
            }
        }
    }
}
