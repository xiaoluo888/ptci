package com.qingji.app.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.qingji.app.App
import com.qingji.app.data.Prefs
import com.qingji.app.service.BubbleService
import com.qingji.app.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

private data class AppEntry(val pkg: String, val label: String)

/**
 * 管理「球在哪些应用里出现」的清单。
 * 判定依据是前台应用的包名，所以这里列的是包，界面上给人看的是应用名。
 */
@Composable
fun AppsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    // 返回键回到设置页，而不是把整个 App 退掉
    BackHandler { onBack() }
    var watched by remember { mutableStateOf(App.prefs.watchedPackages) }

    val apps by produceState(initialValue = emptyList<AppEntry>()) {
        value = withContext(Dispatchers.IO) { loadApps(ctx) }
    }

    val keyword = query.trim().lowercase()
    // 清单里有、但手机上没有桌面入口的包（没装或系统应用），也要能关掉
    val all = remember(apps, watched) {
        val known = apps.map { it.pkg }.toHashSet()
        val extra = watched.filter { it !in known }
            .map { AppEntry(it, App.prefs.sourceName(it).ifEmpty { it }) }
        apps + extra
    }
    val filtered = remember(all, keyword) {
        if (keyword.isEmpty()) all
        else all.filter {
            it.label.lowercase().contains(keyword) || it.pkg.lowercase().contains(keyword)
        }
    }
    val picked = filtered.filter { watched.contains(it.pkg) }
    val rest = filtered.filter { !watched.contains(it.pkg) }

    val toggle: (AppEntry, Boolean) -> Unit = { app, on ->
        val next = watched.toMutableSet()
        if (on) {
            next.add(app.pkg)
            App.prefs.rememberAppName(app.pkg, app.label)
        } else {
            next.remove(app.pkg)
        }
        App.prefs.watchedPackages = next
        watched = next
        BubbleService.refresh()
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.ArrowBackIosNew,
                    contentDescription = "返回",
                    tint = C.ink,
                    modifier = Modifier.size(17.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text("应用列表", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = C.ink)
                Spacer(Modifier.height(2.dp))
                Text(
                    "已选 ${watched.size} 个应用，球只在它们里出现",
                    fontSize = 11.5.sp,
                    color = C.ink3
                )
            }
            Text(
                "恢复默认",
                fontSize = 12.5.sp,
                color = C.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        App.prefs.resetWatched()
                        watched = App.prefs.watchedPackages
                        BubbleService.refresh()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }

        SearchBox(query) { query = it }

        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(top = 6.dp),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            if (picked.isNotEmpty()) {
                item { GroupLabel("已开启 ${picked.size}") }
                items(picked, key = { "on_" + it.pkg }) { app ->
                    AppRow(app, true) { toggle(app, it) }
                }
            }
            if (rest.isNotEmpty()) {
                item { GroupLabel("其他应用 ${rest.size}") }
                items(rest, key = { "off_" + it.pkg }) { app ->
                    AppRow(app, false) { toggle(app, it) }
                }
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        if (keyword.isEmpty()) "正在读取应用列表…" else "没有匹配的应用",
                        fontSize = 12.5.sp,
                        color = C.ink3,
                        modifier = Modifier.padding(start = 24.dp, top = 24.dp)
                    )
                }
            }
            item {
                Text(
                    "判定看的是前台应用的包名：微信小程序算在微信里，支付宝小程序算在支付宝里。",
                    fontSize = 11.sp,
                    color = C.ink3,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp)
                )
            }
        }
    }
}

@Composable
private fun SearchBox(value: String, onChange: (String) -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .fillMaxWidth()
            .background(C.surface, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp, color = C.ink),
            cursorBrush = SolidColor(C.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text("搜索应用名或包名", fontSize = 13.sp, color = C.ink3)
                }
                inner()
            }
        )
        if (value.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "清空",
                tint = C.ink3,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onChange("") }
            )
        }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        color = C.ink3,
        modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 8.dp)
    )
}

@Composable
private fun AppRow(app: AppEntry, on: Boolean, onChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, app.pkg) {
        value = withContext(Dispatchers.IO) { renderIcon(ctx, app.pkg) }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!on) }
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White)
                .border(0.5.dp, C.line, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = icon
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Text(app.label.take(1), fontSize = 14.sp, color = C.accent)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label,
                fontSize = 13.5.sp,
                color = C.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val sub = sourceLabel(app.pkg)
            if (sub.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    sub,
                    fontSize = 10.5.sp,
                    color = C.ink3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = on,
            onCheckedChange = { onChange(it) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = C.accent,
                checkedBorderColor = C.accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = C.line,
                uncheckedBorderColor = C.line
            )
        )
    }
}

/** 自适应图标自带安全区，直接塞进小方块会缩得看不清，按 1.3 倍放大裁掉留白 */

private fun sourceLabel(pkg: String): String =
    Prefs.DEFAULT_WATCHED[pkg]?.let { "记账来源记作 $it" } ?: pkg

private fun loadApps(ctx: Context): List<AppEntry> {
    val pm = ctx.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val infos = runCatching {
        pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    }.getOrDefault(emptyList())

    val seen = HashSet<String>(infos.size)
    val out = ArrayList<AppEntry>(infos.size)
    for (info in infos) {
        val pkg = info.activityInfo?.packageName ?: continue
        if (pkg == ctx.packageName) continue
        if (!seen.add(pkg)) continue
        val label = runCatching {
            info.loadLabel(pm).toString().trim()
        }.getOrNull().orEmpty().ifEmpty { pkg }
        out.add(AppEntry(pkg, label))
    }

    val collator = Collator.getInstance(Locale.CHINA)
    out.sortWith(compareBy(collator) { it.label })
    return out
}

/**
 * 应用图标：先按 192px 画出来，再把四周与角落同色的留白裁掉。
 * 系统图标（尤其 MIUI 的自适应图标）图案只占中间一块，直接塞进小方块会缩得看不清。
 */
private fun renderIcon(ctx: Context, pkg: String): androidx.compose.ui.graphics.ImageBitmap? =
    runCatching {
        val d = ctx.packageManager.getApplicationIcon(pkg)
        val s = 192
        val full = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(full)
        d.setBounds(0, 0, s, s)
        d.draw(canvas)
        (trimBlank(full) ?: full).asImageBitmap()
    }.getOrNull()

private fun trimBlank(src: Bitmap): Bitmap? {
    val w = src.width
    val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val bg = px[0]
    var minX = w
    var minY = h
    var maxX = -1
    var maxY = -1

    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) {
            val p = px[row + x]
            if (((p ushr 24) and 0xFF) < 16) continue
            if (p == bg) continue
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
    }
    if (maxX < 0) return null

    val bw = maxX - minX + 1
    val bh = maxY - minY + 1
    if (bw >= w * 0.92f && bh >= h * 0.92f) return null

    val side = maxOf(bw, bh)
    val pad = (side * 0.10f).toInt()
    val cx = (minX + maxX) / 2
    val cy = (minY + maxY) / 2
    val half = side / 2 + pad
    val left = (cx - half).coerceIn(0, maxOf(0, w - 1))
    val top = (cy - half).coerceIn(0, maxOf(0, h - 1))
    val cw = (half * 2).coerceAtMost(w - left).coerceAtLeast(1)
    val ch = (half * 2).coerceAtMost(h - top).coerceAtLeast(1)
    return runCatching { Bitmap.createBitmap(src, left, top, cw, ch) }.getOrNull()
}
