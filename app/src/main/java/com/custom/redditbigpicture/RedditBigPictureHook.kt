package com.custom.redditbigpicture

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

        XposedBridge.log("RedditBigPicture: Hooked $pkg")

        hookSetLargeIconBitmap(pkg)
        hookSetLargeIconIcon(pkg)
        hookBuilderBuild(pkg)
    }

    private fun hookSetLargeIconBitmap(pkg: String) {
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
                            XposedBridge.log("RedditBigPicture [$pkg]: Captured original Bitmap ${bmp.width}x${bmp.height}")
                        } else {
                            originalIcons.remove(builder)
                        }
                    }
                }
            }
        )
    }

    private fun hookSetLargeIconIcon(pkg: String) {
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
                        val context = getBuilderContext(builder)
                        val bmp = extractBitmapFromIcon(icon, context)
                        if (bmp != null) {
                            originalIcons[builder] = bmp
                            XposedBridge.log("RedditBigPicture [$pkg]: Captured original Icon ${bmp.width}x${bmp.height}")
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

                        // Ignore tiny icons
                        if (bmp.width < 48 || bmp.height < 48) return

                        // Skip group summary notifications
                        val currentNotif = runCatching {
                            XposedHelpers.getObjectField(builder, "mN") as? Notification
                        }.getOrNull()
                        if (currentNotif != null && (currentNotif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
                            return
                        }

                        // Skip if the app already set a BigPictureStyle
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
                        XposedBridge.log(
                            "RedditBigPicture [$pkg]: Applied HD BigPictureStyle (${bmp.width}x${bmp.height})"
                        )
                    } catch (t: Throwable) {
                        XposedBridge.log("RedditBigPicture [$pkg]: Error in build() -> ${t.message}")
                        XposedBridge.log(t)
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
