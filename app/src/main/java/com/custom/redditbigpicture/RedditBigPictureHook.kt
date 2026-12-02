package com.custom.redditbigpicture

import android.app.AndroidAppHelper
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Build
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class RedditBigPictureHook : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "com.reddit.frontpage") return

        XposedBridge.log("RedditBigPicture: Hooked com.reddit.frontpage")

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

                        // Skip if Reddit already provided a BigPicture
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
                            "RedditBigPicture: Found largeIcon ${bitmap.width}x${bitmap.height} " +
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
                        XposedBridge.log("RedditBigPicture: Applied BigPictureStyle successfully")
                    } catch (t: Throwable) {
                        XposedBridge.log("RedditBigPicture: Error -> ${t.message}")
                        XposedBridge.log(t)
                    }
                }
            }
        )
    }

    private fun extractLargeIconBitmap(notif: Notification, context: Context): Bitmap? {
        val icon: Icon? = notif.getLargeIcon()
        if (icon != null) {
            // Try direct internal bitmap first to preserve full resolution
            val directBitmap = runCatching {
                XposedHelpers.callMethod(icon, "getBitmap") as? Bitmap
            }.getOrNull()
            if (directBitmap != null) return directBitmap

            // Fallback: render Icon drawable to Bitmap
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
