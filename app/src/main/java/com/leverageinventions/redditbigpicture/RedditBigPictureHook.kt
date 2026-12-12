package com.leverageinventions.redditbigpicture

import android.app.AndroidAppHelper
import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Bundle
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.Collections
import java.util.WeakHashMap

class RedditBigPictureHook : IXposedHookLoadPackage {

    private val originalIcons = Collections.synchronizedMap(WeakHashMap<Notification.Builder, Bitmap>())

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName
        if (pkg == "android" || pkg == "com.android.systemui" || pkg.contains("webview")) return

        hookSetLargeIconBitmap()
        hookSetLargeIconIcon()
        hookBuilderBuild(pkg)
    }

    private fun hookSetLargeIconBitmap() {
        XposedHelpers.findAndHookMethod(
            Notification.Builder::class.java,
            "setLargeIcon",
            Bitmap::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val builder = param.thisObject as? Notification.Builder ?: return
                        val bmp = param.args[0] as? Bitmap
                        if (bmp != null) {
                            originalIcons[builder] = bmp
                        } else {
                            originalIcons.remove(builder)
                        }
                    }
                }
            }
        )
    }

    private fun hookSetLargeIconIcon() {
        XposedHelpers.findAndHookMethod(
            Notification.Builder::class.java,
            "setLargeIcon",
            Icon::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val builder = param.thisObject as? Notification.Builder ?: return
                        val icon = param.args[0] as? Icon
                        if (icon == null) {
                            originalIcons.remove(builder)
                            return
                        }
                        val bmp = extractBitmapFromIcon(icon, getBuilderContext(builder))
                        if (bmp != null) {
                            originalIcons[builder] = bmp
                        }
                    }
                }
            }
        )
    }

    private fun hookBuilderBuild(pkg: String) {
        XposedHelpers.findAndHookMethod(
            Notification.Builder::class.java,
            "build",
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        val builder = param.thisObject as? Notification.Builder ?: return
                        val bmp = originalIcons.remove(builder) ?: return

                        if (bmp.width < 48 || bmp.height < 48) return

                        val currentNotif = runCatching {
                            XposedHelpers.getObjectField(builder, "mN") as? Notification
                        }.getOrNull()
                        if (currentNotif != null && (currentNotif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
                            return
                        }

                        val currentStyle = runCatching {
                            XposedHelpers.getObjectField(builder, "mStyle")
                        }.getOrNull()
                        if (currentStyle is Notification.BigPictureStyle) {
                            return
                        }

                        val extras = runCatching { builder.extras }.getOrNull()
                            ?: runCatching {
                                XposedHelpers.getObjectField(builder, "mUserExtras") as? Bundle
                            }.getOrNull()

                        val style = Notification.BigPictureStyle()
                            .bigPicture(bmp)
                            .bigLargeIcon(null as Bitmap?)

                        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)
                        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)
                        if (!title.isNullOrEmpty()) {
                            style.setBigContentTitle(title)
                        }
                        if (!text.isNullOrEmpty()) {
                            style.setSummaryText(text)
                        }

                        builder.setStyle(style)
                        XposedBridge.log("BigPicture [$pkg]: ${bmp.width}x${bmp.height}")
                    } catch (t: Throwable) {
                        XposedBridge.log("BigPicture [$pkg] error: ${t.message}")
                    }
                }
            }
        )
    }

    private fun getBuilderContext(builder: Notification.Builder): Context? {
        return runCatching {
            XposedHelpers.getObjectField(builder, "mContext") as? Context
        }.getOrNull() ?: AndroidAppHelper.currentApplication()
    }

    private fun extractBitmapFromIcon(icon: Icon, context: Context?): Bitmap? {
        val directBitmap = runCatching {
            XposedHelpers.callMethod(icon, "getBitmap") as? Bitmap
        }.getOrNull()
        if (directBitmap != null) return directBitmap

        if (context == null) return null
        val drawable = runCatching { icon.loadDrawable(context) }.getOrNull()
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        if (drawable != null && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
            val bmp = Bitmap.createBitmap(
                drawable.intrinsicWidth,
                drawable.intrinsicHeight,
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            return bmp
        }
        return null
    }
}
