package com.paylens.app

import java.nio.ByteBuffer

// Debug harness only. Call from a test Activity on an Android device.
internal fun checkNativeSlipEngine() {
    check(NativeSlipEngine.isLoaded)
    val cls = NativeSlipEngine::class.java
    fun invoke(name:String,vararg args:Any):Any? {
        val m = cls.declaredMethods.single { it.name==name }
        m.isAccessible=true
        return m.invoke(null,*args)
    }
    val b=ByteBuffer.allocateDirect(80*64)
    for(i in 0 until b.capacity()) b.put(i, 42.toByte())
    val light=intArrayOf(9)
    val stats=IntArray(3)
    val pixels=IntArray(32*32)
    val luma=ByteArray(48*48)
    repeat(100) {
      invoke("nativeSharpnessAndLight", b,64,64,80,light)
      check(light[0]==1)
      check(invoke("nativePrepareCenterLuma",b,64,64,80,false,luma,stats)==true)
      check(luma.all { it.toInt()==42 } && stats[0]==1)
      check(invoke("nativeCropUprightGrayToArgb",b,64,64,80,90*(it%4),0,0,32,32,pixels)==true)
      check(pixels.all { it==0xff2a2a2a.toInt() })
    }
    check(invoke("nativePrepareCenterLuma",b,64,64,80,false,ByteArray(1),stats)==false)
    check(invoke("nativeCropUprightGrayToArgb",b,64,64,80,0,0,0,100,100,pixels)==false)
}
