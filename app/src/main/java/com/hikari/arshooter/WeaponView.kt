package com.hikari.arshooter

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.google.android.filament.Camera
import com.google.android.filament.DirectionalLight
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.TransformManager
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/**
 * Настоящая 3D-модель оружия в руках: рендер через Filament на прозрачной поверхности.
 * Если движок не поднялся, приложение остаётся на спрайтах.
 */
class WeaponView(context: Context) : SurfaceView(context), Choreographer.FrameCallback {

    var ready = false
        private set

    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var camera: Camera? = null
    private var swapChain: SwapChain? = null
    private var assetLoader: AssetLoader? = null
    private var asset: FilamentAsset? = null
    private var root: Int = 0
    private var tm: TransformManager? = null

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val main = Handler(Looper.getMainLooper())

    private var weaponIndex = 0
    private var recoil = 0f
    private var reload = 0f
    private var swayX = 0f
    private var swayY = 0f
    private var alive = false

    private val files = arrayOf("weapons/glock.glb", "weapons/m4.glb", "weapons/sniper.glb")
    private val scaleOf = floatArrayOf(1.0f, 1.25f, 1.45f)

    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        isClickable = false
        isFocusable = false
        try {
            setup()
            ready = true
        } catch (e: Throwable) {
            ready = false
        }
    }

    private fun setup() {
        val eng = Engine.create()
        engine = eng
        renderer = eng.createRenderer()
        scene = eng.createScene()
        val v = eng.createView()
        view = v
        camera = eng.createCamera(0)
        assetLoader = AssetLoader(eng)
        tm = eng.createTransformManager()

        camera?.setProjection(30.0, 2.2, 0.1, 20.0, Camera.Fov.VERTICAL)

        val key = eng.createEntity()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.85f, 0.95f, 1.0f)
            .intensity(80000f)
            .direction(-0.35f, -0.55f, -0.75f)
            .castShadows(false)
            .build(eng, key)
        scene?.addEntity(key)

        val rim = eng.createEntity()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.25f, 0.75f)
            .intensity(60000f)
            .direction(0.6f, -0.2f, 0.6f)
            .castShadows(false)
            .build(eng, rim)
        scene?.addEntity(rim)

        val fill = eng.createEntity()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.2f, 0.75f, 1.0f)
            .intensity(30000f)
            .direction(0.2f, 0.7f, -0.5f)
            .castShadows(false)
            .build(eng, fill)
        scene?.addEntity(fill)

        val ibl = IndirectLight.Builder()
            .irradiance(3, floatArrayOf(0.02f, 0.02f, 0.03f, 0.0f, 0.0f, 0.0f, 0.01f, 0.01f, 0.02f))
            .intensity(22000f)
            .build(eng)
        scene?.indirectLight = ibl
        scene?.skybox = null

        renderer?.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = floatArrayOf(0f, 0f, 0f, 0f)
        }

        uiHelper.isOpaque = false
        uiHelper.renderCallback = object : UiHelper.RenderCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine?.destroySwapChain(it) }
                swapChain = engine?.createSwapChain(surface)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let { engine?.destroySwapChain(it) }
                swapChain = null
            }

            override fun onResized(width: Int, height: Int) {
                view?.viewport = Viewport(0, 0, width, height)
                camera?.setProjection(30.0, width.toDouble() / height.coerceAtLeast(1), 0.1, 20.0, Camera.Fov.VERTICAL)
            }
        }
        uiHelper.attachTo(this)
        setWeapon(0)
        alive = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun setWeapon(index: Int) {
        val eng = engine ?: return
        val loader = assetLoader ?: return
        weaponIndex = index.coerceIn(0, files.size - 1)
        try {
            asset?.let { loader.destroyAsset(it) }
            asset = null
            val data = readAsset(files[weaponIndex])
            val buffer = ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder())
            buffer.put(data).rewind()
            val a = loader.createAsset(buffer) ?: return
            loader.loadResources(a)
            asset = a
            val t = tm ?: return
            root = t.create()
            t.setParent(a.root, root)
            scene?.addEntities(a.entities)
        } catch (e: Throwable) {
            asset = null
        }
    }

    private fun readAsset(path: String): ByteArray =
        context.assets.open(path).use { it.readBytes() }

    fun setPose(recoilK: Float, reloadK: Float, sway: Float, bob: Float) {
        recoil = recoilK
        reload = reloadK
        swayX = sway
        swayY = bob
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!alive) return
        renderFrame()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun renderFrame() {
        val eng = engine ?: return
        val r = renderer ?: return
        val v = view ?: return
        val sc = scene ?: return
        val t = tm ?: return
        val chain = swapChain ?: return
        val a = asset ?: return

        // положение оружия в кадре: правый низ, с отдачей, покачиванием и просадкой при перезарядке
        val baseX = 0.62f + swayX * 0.02f
        val baseY = -0.42f + swayY * 0.02f - recoil * 0.06f - reload * 0.30f
        val baseZ = -0.15f + recoil * 0.05f
        val rotZ = (-18f + reload * 26f) * (Math.PI.toFloat() / 180f)
        val rotY = (-24f - recoil * 6f) * (Math.PI.toFloat() / 180f)
        val rotX = (6f + recoil * 10f) * (Math.PI.toFloat() / 180f)
        val s = scaleOf[weaponIndex]

        t.setTransform(root, trs(baseX, baseY, baseZ, rotX, rotY, rotZ, s))

        val eye = floatArrayOf(0f, 0f, 2.2f)
        camera?.lookAt(eye[0].toDouble(), eye[1].toDouble(), eye[2].toDouble(),
            0.0, 0.0, 0.0, 0.0, 1.0, 0.0)

        r.render(v, chain)
    }

    /** Матрица переноса, поворота и масштаба (column-major, как ждёт Filament). */
    private fun trs(tx: Float, ty: Float, tz: Float, rx: Float, ry: Float, rz: Float, s: Float): FloatArray {
        val cx = cos(rx); val sx = sin(rx)
        val cy = cos(ry); val sy = sin(ry)
        val cz = cos(rz); val sz = sin(rz)
        // R = Rz * Ry * Rx
        val m00 = cz * cy
        val m01 = cz * sy * sx - sz * cx
        val m02 = cz * sy * cx + sz * sx
        val m10 = sz * cy
        val m11 = sz * sy * sx + cz * cx
        val m12 = sz * sy * cx - cz * sx
        val m20 = -sy
        val m21 = cy * sx
        val m22 = cy * cx
        return floatArrayOf(
            m00 * s, m10 * s, m20 * s, 0f,
            m01 * s, m11 * s, m21 * s, 0f,
            m02 * s, m12 * s, m22 * s, 0f,
            tx, ty, tz, 1f
        )
    }

    fun destroy() {
        alive = false
        try { uiHelper.detach() } catch (e: Throwable) { }
        try {
            asset?.let { assetLoader?.destroyAsset(it) }
            swapChain?.let { engine?.destroySwapChain(it) }
            engine?.destroy()
        } catch (e: Throwable) { }
    }
}
