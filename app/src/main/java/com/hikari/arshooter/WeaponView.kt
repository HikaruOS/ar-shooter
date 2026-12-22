package com.hikari.arshooter

import android.content.Context
import android.graphics.PixelFormat
import android.view.Choreographer
import android.view.Surface
import android.util.AttributeSet
import android.view.SurfaceView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.TransformManager
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/**
 * Настоящая 3D-модель оружия в руках: рендер Filament на прозрачном слое поверх камеры.
 * Если движок не поднялся, приложение остаётся на спрайтах.
 */
class WeaponView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), Choreographer.FrameCallback {

    var ready = false
        private set

    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var camera: Camera? = null
    private var swapChain: SwapChain? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var asset: FilamentAsset? = null
    private var tm: TransformManager? = null
    private var rootInstance = 0

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)

    private var weaponIndex = 0
    private var recoil = 0f
    private var reload = 0f
    private var swayX = 0f
    private var swayY = 0f
    private var alive = false

    private val files = arrayOf("weapons/glock.glb", "weapons/m4.glb", "weapons/sniper.glb")
    private val scaleOf = floatArrayOf(1.0f, 1.15f, 1.3f)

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
        view = eng.createView()
        camera = eng.createCamera(EntityManager.get().create())
        assetLoader = AssetLoader(eng, UbershaderProvider(eng), EntityManager.get())
        resourceLoader = ResourceLoader(eng)
        tm = eng.getTransformManager()

        camera?.setProjection(32.0, 2.0, 0.1, 30.0, Camera.Fov.VERTICAL)

        addLight(0.85f, 0.95f, 1.0f, 90000f, -0.35f, -0.55f, -0.75f)
        addLight(1.0f, 0.25f, 0.75f, 55000f, 0.6f, -0.2f, 0.6f)
        addLight(0.2f, 0.75f, 1.0f, 35000f, 0.2f, 0.7f, -0.5f)

        val ibl = IndirectLight.Builder()
            .irradiance(3, floatArrayOf(0.03f, 0.03f, 0.04f, 0f, 0f, 0f, 0.02f, 0.02f, 0.03f))
            .intensity(25000f)
            .build(eng)
        scene?.indirectLight = ibl

        renderer?.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = floatArrayOf(0f, 0f, 0f, 0f)
        }

        uiHelper.isOpaque = false
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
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
                camera?.setProjection(32.0, width.toDouble() / height.coerceAtLeast(1), 0.1, 30.0, Camera.Fov.VERTICAL)
            }
        }
        uiHelper.attachTo(this)

        setWeapon(0)
        alive = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun addLight(r: Float, g: Float, b: Float, power: Float, dx: Float, dy: Float, dz: Float) {
        val eng = engine ?: return
        val e = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(r, g, b)
            .intensity(power)
            .direction(dx, dy, dz)
            .castShadows(false)
            .build(eng, e)
        scene?.addEntity(e)
    }

    fun setWeapon(index: Int) {
        val eng = engine ?: return
        val loader = assetLoader ?: return
        val t = tm ?: return
        weaponIndex = index.coerceIn(0, files.size - 1)
        try {
            asset?.let { loader.destroyAsset(it) }
            asset = null
            val data = context.assets.open(files[weaponIndex]).use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder())
            buffer.put(data).rewind()
            val a = loader.createAsset(buffer) ?: return
            resourceLoader?.loadResources(a)
            asset = a
            rootInstance = t.create(0)
            t.setParent(t.getInstance(a.root), rootInstance)
            scene?.addEntities(a.entities)
        } catch (e: Throwable) {
            asset = null
        }
    }

    fun setPose(recoilK: Float, reloadK: Float, sway: Float, bob: Float) {
        recoil = recoilK
        reload = reloadK
        swayX = sway
        swayY = bob
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!alive) return
        renderFrame(frameTimeNanos)
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun renderFrame(frameTimeNanos: Long) {
        val r = renderer ?: return
        val v = view ?: return
        val chain = swapChain ?: return
        val t = tm ?: return
        if (asset == null) return

        val baseX = 0.58f + swayX * 0.02f
        val baseY = -0.40f + swayY * 0.02f - recoil * 0.05f - reload * 0.26f
        val baseZ = -0.20f + recoil * 0.05f
        val rotZ = (-16f + reload * 24f) * (Math.PI.toFloat() / 180f)
        val rotY = (-22f - recoil * 6f) * (Math.PI.toFloat() / 180f)
        val rotX = (5f + recoil * 9f) * (Math.PI.toFloat() / 180f)
        t.setTransform(rootInstance, trs(baseX, baseY, baseZ, rotX, rotY, rotZ, scaleOf[weaponIndex]))

        camera?.lookAt(0.0, 0.0, 2.2, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)

        if (r.beginFrame(chain, frameTimeNanos)) {
            r.render(v)
            r.endFrame()
        }
    }

    /** Матрица переноса, поворота и масштаба, column-major. */
    private fun trs(tx: Float, ty: Float, tz: Float, rx: Float, ry: Float, rz: Float, s: Float): FloatArray {
        val cx = cos(rx); val sx = sin(rx)
        val cy = cos(ry); val sy = sin(ry)
        val cz = cos(rz); val sz = sin(rz)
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
            resourceLoader?.destroy()
            engine?.destroy()
        } catch (e: Throwable) { }
    }
}
