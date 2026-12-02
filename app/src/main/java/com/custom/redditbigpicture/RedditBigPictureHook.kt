package com.custom.redditbigpicture

import android.app.AndroidAppHelper
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class RedditBigPictureHook : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName
        if (pkg == "android" || pkg == "com.android.systemui") return

        XposedBridge.log("RedditBigPicture: Hooked $pkg")

        hookNotificationNotify(pkg)

        if (pkg == "com.reddit.frontpage") {
            hookRedditDiagnostics(lpparam.classLoader)
        }
    }

    private fun hookNotificationNotify(pkg: String) {
        XposedHelpers.findAndHookMethod(
            NotificationManager::class.java,
            "notify",
            String::class.java,
            Int::class.javaPrimitiveType,
            Notification::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        val notif = param.args[2] as? Notification ?: return

                        // Skip group summary notifications
                        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

                        val extras = notif.extras ?: return

                        // Skip if the app already provided a BigPicture
                        if (extras.containsKey(Notification.EXTRA_PICTURE) ||
                            extras.containsKey("android.pictureIcon")
                        ) {
                            return
                        }

                        val context = (runCatching {
                            XposedHelpers.getObjectField(param.thisObject, "mContext") as? Context
                        }.getOrNull()) ?: AndroidAppHelper.currentApplication() ?: return

                        val bitmap = extractLargeIconBitmap(notif, context) ?: return

                        XposedBridge.log(
                            "RedditBigPicture [$pkg]: Found largeIcon ${bitmap.width}x${bitmap.height} " +
                                "(title=${extras.getCharSequence(Notification.EXTRA_TITLE)})"
                        )

                        // Ignore tiny icons
                        if (bitmap.width < 48 || bitmap.height < 48) return

                        val style = Notification.BigPictureStyle()
                            .bigPicture(bitmap)
                            .bigLargeIcon(null as Bitmap?)

                        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
                        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
                        if (!title.isNullOrEmpty()) {
                            style.setBigContentTitle(title)
                        }
                        if (!text.isNullOrEmpty()) {
                            style.setSummaryText(text)
                        }

                        val rebuilt = Notification.Builder.recoverBuilder(context, notif)
                            .setStyle(style)
                            .build()

                        param.args[2] = rebuilt
                        XposedBridge.log("RedditBigPicture [$pkg]: Applied BigPictureStyle successfully")
                    } catch (t: Throwable) {
                        XposedBridge.log("RedditBigPicture [$pkg]: Error -> ${t.message}")
                        XposedBridge.log(t)
                    }
                }
            }
        )
    }

    private fun hookRedditDiagnostics(classLoader: ClassLoader) {
        // 1) Inspect PendingIntent URLs created when Reddit builds notification tap intents
        val logIntentHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCatching {
                    val intent = param.args[2] as? Intent ?: return
                    val found = mutableListOf<String>()
                    intent.dataString?.let {
                        if (it.contains("http", true) || it.contains("reddit", true) || it.contains("/r/", true)) {
                            found.add("data=$it")
                        }
                    }
                    intent.extras?.let { bundle ->
                        for (key in bundle.keySet()) {
                            val v = bundle.get(key)?.toString() ?: continue
                            if (v.contains("http", true) || v.contains("redd.it", true) || v.contains("/comments/", true)) {
                                found.add("$key=${v.take(180)}")
                            }
                        }
                    }
                    if (found.isNotEmpty()) {
                        XposedBridge.log("RedditBigPicture [Intent]: ${found.joinToString(" | ")}")
                    }
                }
            }
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                PendingIntent::class.java,
                "getActivity",
                Context::class.java,
                Int::class.javaPrimitiveType,
                Intent::class.java,
                Int::class.javaPrimitiveType,
                logIntentHook
            )
        }
        runCatching {
            XposedHelpers.findAndHookMethod(
                PendingIntent::class.java,
                "getActivity",
                Context::class.java,
                Int::class.javaPrimitiveType,
                Intent::class.java,
                Int::class.javaPrimitiveType,
                Bundle::class.java,
                logIntentHook
            )
        }

        // 2) Inspect FCM RemoteMessage payload URLs (if class is not obfuscated)
        runCatching {
            val remoteMsgClass = XposedHelpers.findClassIfExists(
                "com.google.firebase.messaging.RemoteMessage",
                classLoader
            ) ?: return
            XposedHelpers.findAndHookMethod(
                remoteMsgClass,
                "getData",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val map = param.result as? Map<*, *> ?: return
                            val urls = map.entries.mapNotNull { (k, v) ->
                                val vs = v?.toString() ?: return@mapNotNull null
                                if (vs.contains("http", true) || vs.contains("redd.it", true) || vs.contains("/comments/", true)) {
                                    "$k=${vs.take(180)}"
                                } else null
                            }
                            if (urls.isNotEmpty()) {
                                XposedBridge.log("RedditBigPicture [FCM]: ${urls.joinToString(" | ")}")
                            }
                        }
                    }
                }
            )
        }
    }

    private fun extractLargeIconBitmap(notif: Notification, context: Context): Bitmap? {
        val icon: Icon? = notif.getLargeIcon()
        if (icon != null) {
            val directBitmap = runCatching {
                XposedHelpers.callMethod(icon, "getBitmap") as? Bitmap
            }.getOrNull()
            if (directBitmap != null) return directBitmap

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
        }

        val extras = notif.extras
        if (extras != null) {
            val extraObj = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_LARGE_ICON, Bitmap::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(Notification.EXTRA_LARGE_ICON) as? Bitmap
            }
            if (extraObj != null) return extraObj
        }

        @Suppress("DEPRECATION")
        return notif.largeIcon
    }
}