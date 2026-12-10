package com.teama.laserguide

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import kotlin.math.*

data class ProcessResult(
    val infoText: String
)

class LaserProcessor {
    companion object {
        const val W = 960
        const val H = 720
        private const val RED_LO_1 = 0.0
        private const val RED_HI_1 = 12.0
        private const val RED_LO_2 = 168.0
        private const val RED_HI_2 = 180.0
        private const val V_MIN = 80.0
    }

    private val kernel = Mat.ones(5, 5, CvType.CV_8U)
    private var yuvMat: Mat? = null
    private var rawBgr = Mat()
    private val frameBgr = Mat(H, W, CvType.CV_8UC3)
    private val frameRgba = Mat(H, W, CvType.CV_8UC4)
    private val hsv = Mat()
    private val mask1 = Mat()
    private val mask2 = Mat()
    private val maskRed = Mat()
    private val maskWhite = Mat()
    private val roiMask = Mat.zeros(H, W, CvType.CV_8UC1)
    private val redBin = Mat.zeros(H, W, CvType.CV_8UC1)
    private val whiteInRed = Mat()
    private val overlay = Mat()
    private val maskSmall = Mat()
    private val maskRgba = Mat()

    private val redBytes = ByteArray(W * H)
    private val cosTable = DoubleArray(120) { i -> cos((2.0 * PI * i) / 120.0) }
    private val sinTable = DoubleArray(120) { i -> sin((2.0 * PI * i) / 120.0) }

    private var lastRoiCx = -1
    private var lastRoiCy = -1
    private var lastRoiR = -1

    val mainBitmap: Bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val maskBitmap: Bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)

    fun processNv21Frame(
        buffer: ByteBuffer,
        srcW: Int,
        srcH: Int,
        s: LaserSettings,
        noLaserLabel: String,
        blobsLabel: String
    ): ProcessResult {
        val needed = srcW * srcH * 3 / 2
        if (buffer.remaining() < needed) {
            return ProcessResult("")
        }
        val bytes = ByteArray(needed)
        buffer.get(bytes)

        val ym = yuvMat
        val yuvH = srcH + srcH / 2
        if (ym == null || ym.rows() != yuvH || ym.cols() != srcW) {
            ym?.release()
            yuvMat = Mat(yuvH, srcW, CvType.CV_8UC1)
        }
        yuvMat!!.put(0, 0, bytes)
        Imgproc.cvtColor(yuvMat, rawBgr, Imgproc.COLOR_YUV2BGR_NV21)

        if (srcW != W || srcH != H) {
            Imgproc.resize(rawBgr, frameBgr, Size(W.toDouble(), H.toDouble()))
        } else {
            rawBgr.copyTo(frameBgr)
        }

        return processBgrFrame(s, noLaserLabel, blobsLabel)
    }

    private fun processBgrFrame(
        s: LaserSettings,
        noLaserLabel: String,
        blobsLabel: String
    ): ProcessResult {
        val cx = s.centerX
        val cy = s.centerY
        val tol = s.centerTol
        val roiR = s.roiRadius
        val whiteMode = s.useWhiteCore

        Imgproc.cvtColor(frameBgr, hsv, Imgproc.COLOR_BGR2HSV)

        Core.inRange(hsv, Scalar(RED_LO_1, s.sMin.toDouble(), V_MIN), Scalar(RED_HI_1, 255.0, 255.0), mask1)
        Core.inRange(hsv, Scalar(RED_LO_2, s.sMin.toDouble(), V_MIN), Scalar(RED_HI_2, 255.0, 255.0), mask2)
        Core.bitwise_or(mask1, mask2, maskRed)
        Imgproc.GaussianBlur(maskRed, maskRed, Size(5.0, 5.0), 0.0)
        Imgproc.morphologyEx(maskRed, maskRed, Imgproc.MORPH_OPEN, kernel)
        Imgproc.morphologyEx(maskRed, maskRed, Imgproc.MORPH_CLOSE, kernel)

        if (cx != lastRoiCx || cy != lastRoiCy || roiR != lastRoiR) {
            roiMask.setTo(Scalar(0.0))
            Imgproc.circle(roiMask, Point(cx.toDouble(), cy.toDouble()), roiR, Scalar(255.0), -1)
            lastRoiCx = cx
            lastRoiCy = cy
            lastRoiR = roiR
        }
        Core.bitwise_and(maskRed, roiMask, maskRed)

        Imgproc.circle(frameBgr, Point(cx.toDouble(), cy.toDouble()), roiR, Scalar(180.0, 180.0, 60.0), 1, Imgproc.LINE_AA)
        Imgproc.circle(frameBgr, Point(cx.toDouble(), cy.toDouble()), tol, Scalar(255.0, 255.0, 0.0), 2, Imgproc.LINE_AA)
        Imgproc.drawMarker(frameBgr, Point(cx.toDouble(), cy.toDouble()), Scalar(255.0, 255.0, 0.0), Imgproc.MARKER_CROSS, 15, 1)

        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(maskRed.clone(), contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()

        val nTotal = contours.size
        var nArea = 0
        var nShape = 0
        var best: MatOfPoint? = null
        var bestArea = 0.0

        for (c in contours) {
            val a = Imgproc.contourArea(c)
            if (a < s.minArea) continue
            nArea++
            if (s.filterShape) {
                val rect = Imgproc.boundingRect(c)
                if (rect.width == 0 || rect.height == 0) continue
                val ratio = min(rect.width, rect.height) / max(rect.width, rect.height).toDouble()
                if (ratio < s.aspectMin) {
                    nShape++
                    continue
                }
            }
            if (a > bestArea) {
                bestArea = a
                best = c
            }
        }

        val infoText: String
        if (best != null) {
            val m = Imgproc.moments(best)
            if (m.m00 != 0.0) {
                var bx = m.m10 / m.m00
                var by = m.m01 / m.m00
                var coreFound = false
                var coverage = 0.0

                if (whiteMode) {
                    Core.inRange(
                        hsv,
                        Scalar(0.0, 0.0, s.whiteMin.toDouble()),
                        Scalar(180.0, s.whiteSMax.toDouble(), 255.0),
                        maskWhite
                    )
                    Imgproc.GaussianBlur(maskWhite, maskWhite, Size(3.0, 3.0), 0.0)
                    Imgproc.morphologyEx(maskWhite, maskWhite, Imgproc.MORPH_OPEN, kernel, Point(-1.0, -1.0), 1)
                    Imgproc.morphologyEx(maskWhite, maskWhite, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)

                    val core = findWhiteCore(best, s)
                    if (core != null) {
                        bx = core.first
                        by = core.second
                        coverage = core.third
                        coreFound = true
                    }
                }

                val bi = Point(bx.roundToInt().toDouble(), by.roundToInt().toDouble())
                val ex = bx - cx
                val ey = by - cy
                val dist = hypot(ex, ey)
                val centered = dist <= tol

                val (lAct, rAct) = getScrewActions(ex, ey, tol)
                val color = if (centered) Scalar(0.0, 220.0, 0.0) else Scalar(0.0, 60.0, 255.0)

                Imgproc.drawContours(frameBgr, listOf(best), -1, color, 1)
                val encCenter = Point()
                val encRadius = FloatArray(1)
                Imgproc.minEnclosingCircle(MatOfPoint2f(*best.toArray()), encCenter, encRadius)
                Imgproc.circle(frameBgr, encCenter, (encRadius[0] + 4f).toInt(), color, 2, Imgproc.LINE_AA)
                Imgproc.circle(frameBgr, bi, 3, color, -1)

                if (whiteMode && coreFound) {
                    Imgproc.circle(frameBgr, bi, 5, Scalar(255.0, 255.0, 255.0), 2, Imgproc.LINE_AA)
                    Imgproc.circle(frameBgr, bi, 2, Scalar(255.0, 255.0, 255.0), -1, Imgproc.LINE_AA)
                    Imgproc.circle(frameBgr, bi, s.haloRMax, Scalar(0.0, 220.0, 0.0), 1, Imgproc.LINE_AA)
                    Imgproc.putText(
                        frameBgr,
                        "Halo ${coverage.roundToInt()}%",
                        Point(bi.x + 10.0, bi.y - 10.0),
                        Imgproc.FONT_HERSHEY_SIMPLEX,
                        0.45,
                        Scalar(0.0, 220.0, 0.0),
                        1,
                        Imgproc.LINE_AA
                    )
                }

                if (!centered) {
                    Imgproc.arrowedLine(
                        frameBgr,
                        bi,
                        Point(cx.toDouble(), cy.toDouble()),
                        Scalar(0.0, 200.0, 255.0),
                        2,
                        Imgproc.LINE_AA,
                        0,
                        0.20
                    )
                }

                drawHud(centered, lAct, rAct)

                val modeTxt = if (whiteMode) "White+Red" else "Red only"
                val coreTxt = if (coreFound) "✓ white + halo ${coverage.roundToInt()}%" else "✗ red only"
                val dxStr = java.lang.String.format(java.util.Locale.US, "%+.1f", ex)
                val dyStr = java.lang.String.format(java.util.Locale.US, "%+.1f", ey)
                val distStr = java.lang.String.format(java.util.Locale.US, "%.1f", dist)
                infoText = " Mode: $modeTxt
" +
                    " dx  : $dxStr px
" +
                    " dy  : $dyStr px
" +
                    " Dist: $distStr px
" +
                    " Area: ${bestArea.toInt()} px²
" +
                    " Core: $coreTxt
" +
                    " $blobsLabel: $nTotal  (✓ $nArea | ✗ $nShape)" 
            } else {
                infoText = noLaserInfo(whiteMode, noLaserLabel, blobsLabel, nTotal, nArea, nShape)
            }
        } else {
            Imgproc.putText(
                frameBgr,
                "NO LASER IN ROI",
                Point(10.0, 28.0),
                Imgproc.FONT_HERSHEY_SIMPLEX,
                0.7,
                Scalar(0.0, 60.0, 255.0),
                2,
                Imgproc.LINE_AA
            )
            infoText = noLaserInfo(whiteMode, noLaserLabel, blobsLabel, nTotal, nArea, nShape)
        }

        for (c in contours) c.release()

        Imgproc.putText(
            frameBgr,
            "M. teama  |  01093087546",
            Point(10.0, (H - 10).toDouble()),
            Imgproc.FONT_HERSHEY_SIMPLEX,
            0.45,
            Scalar(150.0, 150.0, 150.0),
            1,
            Imgproc.LINE_AA
        )

        Imgproc.cvtColor(frameBgr, frameRgba, Imgproc.COLOR_BGR2RGBA)
        Utils.matToBitmap(frameRgba, mainBitmap)

        Imgproc.resize(maskRed, maskSmall, Size(160.0, 120.0))
        Imgproc.cvtColor(maskSmall, maskRgba, Imgproc.COLOR_GRAY2RGBA)
        Utils.matToBitmap(maskRgba, maskBitmap)

        return ProcessResult(infoText)
    }

    private fun noLaserInfo(
        whiteMode: Boolean,
        noLaserLabel: String,
        blobsLabel: String,
        nTotal: Int,
        nArea: Int,
        nShape: Int
    ): String {
        val modeTxt = if (whiteMode) "White+Red" else "Red only"
        return " Mode: $modeTxt
 $noLaserLabel
 $blobsLabel: $nTotal  (✓ $nArea | ✗ $nShape)"
    }

    private fun findWhiteCore(redContour: MatOfPoint, s: LaserSettings): Triple<Double, Double, Double>? {
        redBin.setTo(Scalar(0.0))
        Imgproc.drawContours(redBin, listOf(redContour), -1, Scalar(255.0), -1)
        Core.bitwise_and(maskWhite, redBin, whiteInRed)

        val wcnts = ArrayList<MatOfPoint>()
        val h = Mat()
        Imgproc.findContours(whiteInRed, wcnts, h, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        h.release()
        if (wcnts.isEmpty()) return null

        wcnts.sortByDescending { Imgproc.contourArea(it) }
        maskRed.get(0, 0, redBytes)

        var result: Triple<Double, Double, Double>? = null
        for (wc in wcnts) {
            val warea = Imgproc.contourArea(wc)
            if (warea < 5.0) continue
            val perim = Imgproc.arcLength(MatOfPoint2f(*wc.toArray()), true)
            if (perim < 1.0) continue
            val circularity = 4.0 * PI * warea / (perim * perim)
            if (circularity < 0.35) continue
            val mw = Imgproc.moments(wc)
            if (mw.m00 == 0.0) continue
            val wx = mw.m10 / mw.m00
            val wy = mw.m01 / mw.m00

            val (ok, cov) = verifyLaserHalo(wx, wy, s)
            if (ok) {
                result = Triple(wx, wy, cov)
                break
            }
        }
        for (wc in wcnts) wc.release()
        return result
    }

    private fun verifyLaserHalo(cx: Double, cy: Double, s: LaserSettings): Pair<Boolean, Double> {
        val rIn = s.haloRMin
        val rOut = s.haloRMax
        val need = s.haloCoverage
        if (rOut <= rIn) return false to 0.0

        var hits = 0
        for (i in 0 until 120) {
            val dx = cosTable[i]
            val dy = sinTable[i]
            var found = false
            for (r in rIn..rOut) {
                val x = (cx + dx * r).roundToInt()
                val y = (cy + dy * r).roundToInt()
                if (x in 0 until W && y in 0 until H) {
                    if ((redBytes[y * W + x].toInt() and 0xFF) > 0) {
                        found = true
                        break
                    }
                }
            }
            if (found) hits++
        }
        val cov = 100.0 * hits / 120.0
        return (cov >= need) to cov
    }

    private fun getScrewActions(ex: Double, ey: Double, tol: Int): Pair<String?, String?> {
        if (abs(ex) <= tol && abs(ey) <= tol) return null to null
        val isLeft = ex < -tol
        val isRight = ex > tol
        val isTop = ey < -tol
        val isBottom = ey > tol
        var l: String? = null
        var r: String? = null
        when {
            isLeft && isTop -> l = "CCW"
            isRight && isTop -> r = "CCW"
            isLeft && isBottom -> l = "CW"
            isRight && isBottom -> r = "CW"
            isTop -> { l = "CCW"; r = "CCW" }
            isBottom -> { l = "CW"; r = "CW" }
            isLeft -> { l = "CW"; r = "CCW" }
            isRight -> { l = "CCW"; r = "CW" }
        }
        return l to r
    }

    private fun drawHud(centered: Boolean, lAct: String?, rAct: String?) {
        val hudW = 480.0
        val hudH = 100.0
        val hudX = (W - hudW) / 2.0
        val hudY = H - hudH - 10.0

        frameBgr.copyTo(overlay)
        Imgproc.rectangle(overlay, Point(hudX, hudY), Point(hudX + hudW, hudY + hudH), Scalar(20.0, 20.0, 20.0), -1)
        Core.addWeighted(overlay, 0.88, frameBgr, 0.12, 0.0, frameBgr)
        Imgproc.rectangle(frameBgr, Point(hudX, hudY), Point(hudX + hudW, hudY + hudH), Scalar(120.0, 120.0, 120.0), 1)

        if (centered) {
            Imgproc.putText(frameBgr, "CENTERED", Point(hudX + 130.0, hudY + 65.0), Imgproc.FONT_HERSHEY_SIMPLEX, 1.4, Scalar(0.0, 220.0, 0.0), 3, Imgproc.LINE_AA)
            Imgproc.putText(frameBgr, "OK", Point(hudX + 380.0, hudY + 65.0), Imgproc.FONT_HERSHEY_SIMPLEX, 1.0, Scalar(0.0, 220.0, 0.0), 2, Imgproc.LINE_AA)
        } else {
            Imgproc.line(frameBgr, Point(hudX + hudW / 2.0, hudY + 10.0), Point(hudX + hudW / 2.0, hudY + hudH - 10.0), Scalar(80.0, 80.0, 80.0), 1)

            Imgproc.putText(frameBgr, "LEFT SCREW", Point(hudX + 20.0, hudY + 30.0), Imgproc.FONT_HERSHEY_DUPLEX, 0.6, Scalar(180.0, 180.0, 180.0), 1, Imgproc.LINE_AA)
            val lColor = if (lAct != null) Scalar(0.0, 255.0, 255.0) else Scalar(0.0, 220.0, 0.0)
            if (lAct != null) {
                Imgproc.putText(frameBgr, lAct, Point(hudX + 20.0, hudY + 70.0), Imgproc.FONT_HERSHEY_DUPLEX, 0.85, lColor, 2, Imgproc.LINE_AA)
                drawScrewArrow((hudX + 130.0).toInt(), (hudY + 58.0).toInt(), lAct, lColor)
            } else {
                Imgproc.putText(frameBgr, "OK", Point(hudX + 20.0, hudY + 70.0), Imgproc.FONT_HERSHEY_DUPLEX, 0.85, lColor, 2, Imgproc.LINE_AA)
            }

            Imgproc.putText(frameBgr, "RIGHT SCREW", Point(hudX + 260.0, hudY + 30.0), Imgproc.FONT_HERSHEY_DUPLEX, 0.6, Scalar(180.0, 180.0, 180.0), 1, Imgproc.LINE_AA)
            val rColor = if (rAct != null) Scalar(0.0, 255.0, 255.0) else Scalar(0.0, 220.0, 0.0)
            if (rAct != null) {
                Imgproc.putText(frameBgr, rAct, Point(hudX + 260.0, hudY + 70.0), Imgproc.FONT_HERSHEY_DUPLEX, 0.85, rColor, 2, Imgproc.LINE_AA)
                drawScrewArrow((hudX + 370.0).toInt(), (hudY + 58.0).toInt(), rAct, rColor)
            } else {
                Imgproc.putText(frameBgr, "OK", Point(hudX + 260.0, hudY + 70.0), Imgproc.FONT_HERSHEY_DUPLEX, 0.85, rColor, 2, Imgproc.LINE_AA)
            }
        }
    }

    private fun drawScrewArrow(cx: Int, cy: Int, action: String, color: Scalar) {
        val r = 16.0
        val headLen = 7.0
        val headAngle = Math.toRadians(30.0)
        Imgproc.ellipse(frameBgr, Point(cx.toDouble(), cy.toDouble()), Size(r, r), 0.0, 200.0, 340.0, color, 2, Imgproc.LINE_AA, 0)

        val tipDeg: Double
        val dx: Double
        val dy: Double
        if (action == "CW") {
            tipDeg = 340.0
            val ar = Math.toRadians(tipDeg)
            dx = -sin(ar)
            dy = cos(ar)
        } else {
            tipDeg = 200.0
            val ar = Math.toRadians(tipDeg)
            dx = sin(ar)
            dy = -cos(ar)
        }

        val tipX = cx + r * cos(Math.toRadians(tipDeg))
        val tipY = cy + r * sin(Math.toRadians(tipDeg))
        val backAngle = atan2(-dy, -dx)

        val p1X = tipX + headLen * cos(backAngle + headAngle)
        val p1Y = tipY + headLen * sin(backAngle + headAngle)
        val p2X = tipX + headLen * cos(backAngle - headAngle)
        val p2Y = tipY + headLen * sin(backAngle - headAngle)

        Imgproc.line(frameBgr, Point(tipX, tipY), Point(p1X, p1Y), color, 2, Imgproc.LINE_AA)
        Imgproc.line(frameBgr, Point(tipX, tipY), Point(p2X, p2Y), color, 2, Imgproc.LINE_AA)
    }

    fun release() {
        yuvMat?.release()
        rawBgr.release()
        frameBgr.release()
        frameRgba.release()
        hsv.release()
        mask1.release()
        mask2.release()
        maskRed.release()
        maskWhite.release()
        roiMask.release()
        redBin.release()
        whiteInRed.release()
        overlay.release()
        maskSmall.release()
        maskRgba.release()
        kernel.release()
    }
}
