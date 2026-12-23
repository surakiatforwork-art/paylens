import SwiftUI
import AVFoundation
import Vision
import ImageIO
import CoreImage

struct SlipReading {
    var frameAspect: CGFloat = 0.75
    var qr: CGRect?
    var amountBox: CGRect?
    var raw: String?
    var cents: Int?
    var stable = false
    var message = "ให้เห็น QR และยอดเงินพร้อมกัน"
}

private enum SlipText {
    static func fields(_ s: String) -> [(String,String)]? {
        let a=Array(s);var i=0;var list:[(String,String)]=[]
        while i<a.count {
            guard i+4<=a.count,let length=Int(String(a[i+2..<i+4])),length>0,i+4+length<=a.count else{return nil}
            let key=String(a[i..<i+2]);guard !list.contains(where:{$0.0==key}) else{return nil}
            list.append((key,String(a[i+4..<i+4+length])));i+=4+length
        }
        return list
    }
    static func bank(_ raw:String)->String? {
        guard (30...128).contains(raw.utf8.count),raw.utf8.allSatisfy({(32...126).contains($0)}),
              let f=fields(raw),f.map({$0.0}) == ["00","51","91"],f[1].1=="TH",
              let g=fields(f[0].1),Set(g.map{$0.0})==Set(["00","01","02"]),
              g.first(where:{$0.0=="00"})?.1=="000001",
              let id=g.first(where:{$0.0=="01"})?.1,id.range(of:"^[0-9]{3}$",options:.regularExpression) != nil,
              let ref=g.first(where:{$0.0=="02"})?.1, !ref.isEmpty,ref.count<=25,
              f[2].1.count==4,PromptQR.crc(String(raw.dropLast(4)))==f[2].1 else{return nil}
        return id
    }
    static func parse(_ text:String)->Int? {
        let s=text.trimmingCharacters(in:.whitespacesAndNewlines)
        guard let re=try? NSRegularExpression(pattern:"^(?:฿\\s*)?([0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,8})\\.([0-9]{2})(?:\\s*(?:บาท|THB|[^\\d.,:/+\\-]{1,8}))?$",options:.caseInsensitive),
              let m=re.firstMatch(in:s,range:NSRange(s.startIndex...,in:s)),
              let a=Range(m.range(at:1),in:s),let b=Range(m.range(at:2),in:s),
              let baht=Int(s[a].replacingOccurrences(of:",",with:"")),let satang=Int(s[b]),baht*100+satang>0 else{return nil}
        return baht*100+satang
    }
    // Vision uses normalized coordinates with the origin at the lower-left.
    static func region(bank:String, qr:CGRect, width:CGFloat,height:CGFloat)->CGRect {
        let unit=max(qr.width*width,qr.height*height)
        let x=qr.midX,y=qr.midY,dx=unit/width,dy=unit/height
        let r:CGRect
        switch bank {
        case "004": r=CGRect(x:x-4.9*dx,y:y-0.55*dy,width:4.55*dx,height:1.9*dy)
        case "006": r=CGRect(x:x-1.15*dx,y:y-4.56*dy,width:2.02*dx,height:0.64*dy)
        case "014": r=CGRect(x:x-2.4*dx,y:y+0.56*dy,width:3.65*dx,height:1.16*dy)
        default: r=CGRect(x:0,y:0,width:1,height:1)
        }
        return r.intersection(CGRect(x:0,y:0,width:1,height:1))
    }
    static func rotate(_ box:CGRect, _ turn:Int)->CGRect {
        switch turn {
        case 1: return CGRect(x:box.minY,y:1-box.maxX,width:box.height,height:box.width)
        case 2: return CGRect(x:1-box.maxX,y:1-box.maxY,width:box.width,height:box.height)
        case 3: return CGRect(x:1-box.maxY,y:box.minX,width:box.height,height:box.width)
        default:return box
        }
    }
    static func amount(_ lines:[VNRecognizedTextObservation],bank:String,qr:CGRect,width:CGFloat,height:CGFloat,region:CGRect)->(Int,CGRect)? {
        let unit=max(qr.width*width,qr.height*height)
        guard unit>=24 else{return nil}
        var candidates:[(Int,CGRect)]=[]
        for line in lines {
            guard let t=line.topCandidates(1).first else{continue}
            let s=t.string, b=line.boundingBox
            let box=CGRect(x:region.minX+b.minX*region.width,y:region.minY+b.minY*region.height,
                           width:b.width*region.width,height:b.height*region.height)
            let u=(box.midX-qr.midX)*width/unit
            let v=(qr.midY-box.midY)*height/unit
            let isFee=s.localizedCaseInsensitiveContains("fee") || s.contains("ค่าธรรมเนียม") || s.contains("คงเหลือ")
            let relevant:Bool
            switch bank {
            case "004": relevant = ((CGFloat(-4.5) ... CGFloat(-2.65)).contains(u) && (-0.43 ... 0.18).contains(v)) || ((-2.65 ... -0.72).contains(u) && (-0.95 ... -0.22).contains(v))
            case "006": relevant = (-0.76 ... 0.57).contains(u) && (4.04 ... 4.48).contains(v)
            case "014": relevant = (-2.4 ... 1.25).contains(u) && (-1.72 ... -0.56).contains(v)
            default: relevant = true
            }
            guard relevant else{continue}
            guard let n=parse(s) else{continue}
            if isFee || t.confidence<0.60 || b.minX<=0.002 || b.maxX>=0.998{return nil}
            candidates.append((n,box))
        }
        guard Set(candidates.map{$0.0}).count==1,let match=candidates.first else{return nil}
        return match
    }
}
final class SlipCamera: NSObject, ObservableObject, AVCaptureVideoDataOutputSampleBufferDelegate {
    let session=AVCaptureSession()
    private let work=DispatchQueue(label:"paylens.camera",qos:.userInitiated)
    @Published var reading=SlipReading()
    @Published var zoom:CGFloat=1
    @Published var maxZoom:CGFloat=1
    @Published var denied=false
    var delivered:((String,Int)->Void)?
    private var device:AVCaptureDevice?
    private var output:AVCaptureVideoDataOutput?
    private var active=false
    private var generation=0
    private var lastFrame=Date.distantPast
    private var readings:[(String,Int,Date)]=[]
    private var lastSeen=Date.distantPast
    private var lastZoom=Date.distantPast
    private var automatic=true
    private var front=true
    private var startTime=Date()
    private var lastRaw=""
    private var preferredTurn=0
    private var probe=0
    private var orientation:AVCaptureVideoOrientation = .portrait

    func start(front:Bool) {
        if AVCaptureDevice.authorizationStatus(for:.video) == .notDetermined {
            AVCaptureDevice.requestAccess(for:.video){[weak self] ok in
                DispatchQueue.main.async{if ok{self?.start(front:front)}else{self?.denied=true}}
            }
            return
        }
        guard AVCaptureDevice.authorizationStatus(for:.video) == .authorized else{denied=true;return}
        work.async{[weak self] in self?.configure(front:front)}
    }
    private func configure(front:Bool) {
        active=false;generation+=1;readings=[];lastSeen = .distantPast;startTime=Date();automatic=true
        session.beginConfiguration()
        session.inputs.forEach{session.removeInput($0)}
        session.outputs.forEach{session.removeOutput($0)}
        session.sessionPreset=session.canSetSessionPreset(.hd1920x1080) ? .hd1920x1080:.high
        guard let d=AVCaptureDevice.default(.builtInWideAngleCamera,for:.video,position:front ? .front:.back),
              let input=try? AVCaptureDeviceInput(device:d),session.canAddInput(input) else{
            session.commitConfiguration()
            DispatchQueue.main.async{self.reading.message="ไม่สามารถเปิดกล้องได้"};return
        }
        session.addInput(input);device=d;self.front=front
        let video=AVCaptureVideoDataOutput()
        video.alwaysDiscardsLateVideoFrames=true
        video.videoSettings=[kCVPixelBufferPixelFormatTypeKey as String:kCVPixelFormatType_420YpCbCr8BiPlanarFullRange]
        video.setSampleBufferDelegate(self,queue:work)
        guard session.canAddOutput(video) else{session.commitConfiguration();return}
        session.addOutput(video);output=video
        applyOrientation()
        session.commitConfiguration()
        do {
            try d.lockForConfiguration()
            if d.isFocusModeSupported(.continuousAutoFocus){d.focusMode = .continuousAutoFocus}
            if d.isExposureModeSupported(.continuousAutoExposure){d.exposureMode = .continuousAutoExposure}
            d.unlockForConfiguration()
        }catch{}
        setZoomOnQueue(front ? 1.5:1)
        if !session.isRunning{session.startRunning()}
        active=true
    }
    func stop(){work.async{[weak self] in guard let self=self else{return};self.active=false;self.generation+=1;if self.session.isRunning{self.session.stopRunning()}}}
    func setOrientation(_ value: AVCaptureVideoOrientation) {
        work.async{[weak self] in guard let self=self,self.orientation != value else{return};self.orientation=value;self.readings=[];self.applyOrientation()}
    }
    private func applyOrientation(){
        if let c=output?.connection(with:.video){
            if c.isVideoOrientationSupported{c.videoOrientation=orientation}
            if c.isVideoMirroringSupported{c.automaticallyAdjustsVideoMirroring=false;c.isVideoMirrored=false}
        }
    }
    func manual(_ value:CGFloat) {work.async{[weak self] in self?.automatic=false;self?.setZoomOnQueue(value)}}
    func auto(){work.async{[weak self] in guard let self=self else{return};self.automatic=true;self.startTime=Date();self.lastSeen = .distantPast;self.setZoomOnQueue(self.front ? 1.5:1)}}
    func focus(_ point:CGPoint){
        work.async{[weak self] in guard let d=self?.device else{return};do{
            try d.lockForConfiguration()
            if d.isFocusPointOfInterestSupported && d.isFocusModeSupported(.autoFocus){d.focusPointOfInterest=point;d.focusMode = .autoFocus}
            if d.isExposurePointOfInterestSupported && d.isExposureModeSupported(.continuousAutoExposure){d.exposurePointOfInterest=point;d.exposureMode = .continuousAutoExposure}
            d.unlockForConfiguration()
        }catch{}}
    }
    private func setZoomOnQueue(_ value:CGFloat) {
        guard let d=device else{return}
        let maximum=d.maxAvailableVideoZoomFactor
        let next=max(d.minAvailableVideoZoomFactor,min(maximum,value))
        do{try d.lockForConfiguration();d.videoZoomFactor=next;d.unlockForConfiguration()
            DispatchQueue.main.async{self.zoom=next;self.maxZoom=maximum}
        }catch{}
    }
    func captureOutput(_ output:AVCaptureOutput,didOutput sampleBuffer:CMSampleBuffer,from connection:AVCaptureConnection) {
        let now=Date()
        guard active,now.timeIntervalSince(lastFrame)>0.14,let buffer=CMSampleBufferGetImageBuffer(sampleBuffer) else{return}
        lastFrame=now
        let handler=VNImageRequestHandler(cvPixelBuffer:buffer,orientation:.up,options:[:])
        let barcode=VNDetectBarcodesRequest();barcode.symbologies=[.qr]
        do {
            try handler.perform([barcode])
            guard let codes=barcode.results,codes.count==1,let code=codes.first,let raw=code.payloadStringValue else{
                if automatic,now.timeIntervalSince(lastSeen)>1.3,now.timeIntervalSince(lastZoom)>0.7{
                    let elapsed=now.timeIntervalSince(startTime).truncatingRemainder(dividingBy:4.0)
                    setZoomOnQueue(elapsed<1.4 ? (front ? 1.5:1):elapsed<2.4 ? 2.2:elapsed<3.1 ? 3:1)
                    lastZoom=now
                }
                publish(SlipReading(message:"ถือสลิปให้เห็น QR และยอดพร้อมกัน"));return
            }
            let box=code.boundingBox;lastSeen=now
            guard let bank=SlipText.bank(raw) else{publish(SlipReading(qr:box,message:"กรุณาแสดง QR บนสลิป"));return}
            let width=CGFloat(CVPixelBufferGetWidth(buffer)),height=CGFloat(CVPixelBufferGetHeight(buffer))
            if raw != lastRaw { lastRaw=raw;preferredTurn=0;probe=0 }
            let turn=probe == 0 ? preferredTurn:(preferredTurn+[0,2,1,3][probe])%4
            let rotated=CIImage(cvPixelBuffer:buffer).oriented(forExifOrientation:[1,6,3,8][turn])
            let posed=rotated.transformed(by:CGAffineTransform(translationX:-rotated.extent.minX,y:-rotated.extent.minY))
            let w=posed.extent.width,h=posed.extent.height
            let q=SlipText.rotate(box,turn)
            let region=SlipText.region(bank:bank,qr:q,width:w,height:h)
            var amount:(Int,CGRect)?
            var predicted:CGRect?
            if !region.isNull,region.width*w>=24,region.height*h>=18 {
                predicted=SlipText.rotate(region,(4-turn)%4)
                let pixels=CGRect(x:region.minX*w,y:region.minY*h,width:region.width*w,height:region.height*h)
                let crop=posed.cropped(to:pixels)
                let factor=min(3,max(1,190/max(q.width*w,q.height*h)))
                let gain=min(factor,sqrt(1_200_000/max(1,pixels.width*pixels.height)))
                let enlarged=crop.transformed(by:CGAffineTransform(translationX:-pixels.minX,y:-pixels.minY))
                    .transformed(by:CGAffineTransform(scaleX:gain,y:gain))
                let text=VNRecognizeTextRequest()
                text.recognitionLevel = .accurate
                text.usesLanguageCorrection=false
                text.recognitionLanguages=["en-US"]
                try VNImageRequestHandler(ciImage:enlarged,options:[:]).perform([text])
                if let match=SlipText.amount(text.results ?? [],bank:bank,qr:q,width:w,height:h,region:region) {
                    amount=(match.0,SlipText.rotate(match.1,(4-turn)%4))
                }
            }
            if amount != nil{preferredTurn=turn;probe=0}else{probe=(probe+1)%4}
            var r=SlipReading(frameAspect:width/height,qr:box,message:"กำลังค้นหายอดเงิน")
            r.raw=raw;r.cents=amount?.0;r.amountBox=amount?.1 ?? predicted
            if let n=amount?.0 {
                readings.removeAll{now.timeIntervalSince($0.2)>2 || $0.0 != raw}
                readings.append((raw,n,now));if readings.count>5{readings.removeFirst()}
                let matches=readings.filter{$0.1==n}.count
                r.stable=matches>=2 && matches*5>=readings.count*3
                r.message="อ่านยอด "+money(n)+" บาท"
            }else if automatic,now.timeIntervalSince(lastZoom)>0.6,let d=device{
                let size=max(box.width,box.height)
                let unit=max(box.width*width,box.height*height)
                let y=box.midY
                let x=box.midX
                let minX=bank=="004" ? x-4.5*unit/width:x-box.width/2
                let minY=bank=="006" ? y-4.56*unit/height:box.minY
                if minX<0.02 || minY<0.02 || size>0.25 {
                    setZoomOnQueue(d.videoZoomFactor/1.25)
                }else if size<0.12 {
                    let extent=max(abs(x-0.5)+box.width/2,abs(y-0.5)+box.height/2)
                    setZoomOnQueue(d.videoZoomFactor*min(1.35,0.46/max(extent,0.01)))
                }
                lastZoom=now
            }
            publish(r)
        }catch{publish(SlipReading(message:"กำลังปรับกล้อง"))}
    }
    private func publish(_ value:SlipReading){
        DispatchQueue.main.async{[weak self] in guard let self=self else{return};self.reading=value
            if value.stable,let raw=value.raw,let cents=value.cents{self.delivered?(raw,cents)}
        }
    }
}

final class CameraSurface:UIView {
    override class var layerClass:AnyClass{AVCaptureVideoPreviewLayer.self}
    var preview:AVCaptureVideoPreviewLayer{layer as! AVCaptureVideoPreviewLayer}
}
struct CameraPreview:UIViewRepresentable {
    let camera:SlipCamera
    let orientation:AVCaptureVideoOrientation
    func makeUIView(context:Context)->CameraSurface{
        let view=CameraSurface();view.preview.session=camera.session;view.preview.videoGravity = .resizeAspect
        view.addGestureRecognizer(UITapGestureRecognizer(target:context.coordinator,action:#selector(Coordinator.tap(_:))))
        return view
    }
    func updateUIView(_ view:CameraSurface,context:Context){
        if let c=view.preview.connection{if c.isVideoOrientationSupported{c.videoOrientation=orientation}
            if c.isVideoMirroringSupported{c.automaticallyAdjustsVideoMirroring=false;c.isVideoMirrored=false}}
        camera.setOrientation(orientation)
    }
    func makeCoordinator()->Coordinator{Coordinator(camera)}
    final class Coordinator:NSObject{
        let camera:SlipCamera
        init(_ camera:SlipCamera){self.camera=camera}
        @objc func tap(_ g:UITapGestureRecognizer){
            guard let v=g.view as? CameraSurface else{return}
            camera.focus(v.preview.captureDevicePointConverted(fromLayerPoint:g.location(in:v)))
        }
    }
}
