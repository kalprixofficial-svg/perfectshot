def ed(p,*rs):
    s=open(p).read()
    for a,b in rs:
        assert a in s,(p,a); s=s.replace(a,b,1)
    open(p,'w').write(s)
C='core-camera/src/main/java/com/kalprix/perfectshot/camera/CameraController.kt'
ed(C,('                if (!processing && isPro && recorder.isRecording && now - levelShownAt >= 120) {','                Off.calls++\n                if ("m" !in Off.what && !processing && isPro && recorder.isRecording && (now - levelShownAt >= 120 || "f" in Off.what)) {'),
('stereo = isPro,','stereo = isPro && "s" !in Off.what,'),
('isPro -> listOf(Setup.VIDEO_LOOKING, Setup.VIDEO)','isPro -> if ("a" in Off.what) listOf(Setup.VIDEO) else listOf(Setup.VIDEO_LOOKING, Setup.VIDEO)'))
s=open(C).read()+'\nobject Off { @Volatile var what = ""; @Volatile var calls = 0 }\n'; open(C,'w').write(s)
