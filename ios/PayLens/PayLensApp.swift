import SwiftUI
import AVFoundation
import CryptoKit
import UIKit

private let green=Color(red:0.09,green:0.43,blue:0.34)
private let mint=Color(red:0.88,green:0.95,blue:0.91)
private let payBackground=Color(red:0.95,green:0.97,blue:0.96)

final class Ledger:ObservableObject {
    @Published var records:[Payment]=[]
    private let key="paylens.ledger.v1"
    init(){
        if let data=UserDefaults.standard.data(forKey:key),let decoded=try? JSONDecoder().decode([Payment].self,from:data){records=decoded}
    }
    private func save(){if let data=try? JSONEncoder().encode(records){UserDefaults.standard.set(data,forKey:key)}}
    func create(_ cents:Int,_ proxy:String,_ demo:Bool)->Payment{
        let p=Payment(cents:cents,proxy:proxy,demo:demo);records.insert(p,at:0);save();return p
    }
    func cancel(_ p:Payment){guard let i=records.firstIndex(where:{$0.id==p.id}),records[i].status != .cancelled else{return};records[i].status = .cancelled;save()}
    func observe(_ p:Payment,_ raw:String,_ cents:Int)->String?{
        guard let i=records.firstIndex(where:{$0.id==p.id}),records[i].status == .pending else{return "รายการนี้ปิดแล้ว"}
        guard cents==p.cents else{return "ยอดไม่ตรง · สลิป "+money(cents)+" บาท"}
        let ref=SHA256.hash(data:Data(raw.utf8)).map{String(format:"%02x",$0)}.joined()
        guard !records.contains(where:{$0.reference==ref}) else{return "พบสลิปเดิมในประวัติ"}
        records[i].status = .paid;records[i].reference=ref;save();return nil
    }
}
@main struct PayLensApp:App{
    var body:some Scene{WindowGroup{RootView().preferredColorScheme(.light)}}
}
struct RootView:View{
    @StateObject private var ledger=Ledger()
    @AppStorage("proxy") private var proxy=""
    @AppStorage("demo") private var demo=true
    @AppStorage("front") private var front=true
    @AppStorage("speech") private var speech=1.25
    @State private var calc=Calculator()
    @State private var tab=0
    @State private var active:Payment?
    @State private var cancelTarget:Payment?
    @State private var notice=""
    @State private var showNotice=false
    @State private var synth=AVSpeechSynthesizer()
    var body:some View{
        TabView(selection:$tab){
            VStack(spacing:6){
                HStack{Text("PayLens").font(.title2.bold()).foregroundStyle(green);Spacer();Text(demo ? "โหมดทดลอง":"ออฟไลน์").font(.caption.bold()).padding(7).background(mint,in:Capsule())}.padding(.horizontal)
                GeometryReader{g in
                    let wide=g.size.width>g.size.height
                    if wide{HStack(spacing:12){VStack{summary;submit}.frame(maxWidth:.infinity);keypad.frame(maxWidth:.infinity)}}else{VStack(spacing:8){summary;keypad;submit}}
                }.padding(.horizontal,10).padding(.bottom,6)
            }.background(payBackground).tabItem{Label("รับชำระเงิน",systemImage:"qrcode.viewfinder")}.tag(0)
            NavigationView{
                List{
                    if ledger.records.isEmpty{Text("ยังไม่มีรายการรับชำระ").foregroundStyle(.secondary)}
                    ForEach(ledger.records){p in
                        VStack(alignment:.leading,spacing:8){
                            HStack{Text(money(p.cents)+" บาท").font(.headline);Spacer();Text(p.status == .pending ? "รอชำระ":p.status == .paid ? "อ่านสลิปแล้ว":"ยกเลิก").font(.caption.bold()).foregroundStyle(p.status == .paid ? green:.secondary)}
                            Text(p.date.formatted(date:.abbreviated,time:.shortened)+(p.demo ? " · ทดลอง":"")).font(.caption).foregroundStyle(.secondary)
                            HStack{if p.status != .cancelled{Button("ยกเลิกรายการ"){cancelTarget=p}.foregroundStyle(.red).buttonStyle(.borderless)}
                                Spacer()
                                if p.status == .pending{Button("เปิด QR และกล้อง"){active=p}.buttonStyle(.borderless)}
                            }
                        }.padding(.vertical,4)
                    }
                }.navigationTitle("รายการทั้งหมด")
            }.navigationViewStyle(.stack).tabItem{Label("รายการทั้งหมด",systemImage:"list.bullet.rectangle")}.tag(1)
            NavigationView{
                Form{
                    Section("พร้อมเพย์"){
                        TextField("หมายเลขพร้อมเพย์",text:$proxy).keyboardType(.phonePad).textContentType(.telephoneNumber)
                        Toggle("โหมดทดลอง",isOn:$demo)
                        if !demo && PromptQR.normalize(proxy)==nil {Text("กรุณาระบุหมายเลขพร้อมเพย์ให้ถูกต้อง").foregroundStyle(.red)}
                    }
                    Section("กล้อง"){Toggle("ใช้กล้องหน้า",isOn:$front)}
                    Section("เสียง"){
                        HStack{Text("ความเร็วการพูด");Spacer();Text(String(format:"%.2f×",speech))}
                        Slider(value:$speech,in:0.75...2,step:0.05)
                        Button("ทดสอบเสียง"){announce(2500)}
                    }
                    Section("ข้อมูล"){
                        Text("PayLens iOS 1.0.0")
                        Text("ตรวจยอดจากภาพสลิปในเครื่อง โปรดตรวจยอดเข้าจริงในแอปธนาคาร")
                    }
                }.navigationTitle("ตั้งค่า")
            }.navigationViewStyle(.stack).tabItem{Label("ตั้งค่า",systemImage:"gearshape")}.tag(2)
        }.tint(green)
        .sheet(item:$active){p in
            PaymentSheet(payment:p,front:$front,onReading:{raw,cents in
                if let error=ledger.observe(p,raw,cents){return error}
                active=nil;calc=Calculator();announce(cents);notice="อ่านสลิปตรงยอด \(money(cents)) บาท";showNotice=true;return nil
            },onDemo:{
                if ledger.observe(p,"demo-"+p.id.uuidString,p.cents)==nil{active=nil;calc=Calculator();announce(p.cents);notice="จำลองสำเร็จ";showNotice=true}
            })
        }
        .confirmationDialog("ยกเลิกรายการ?",isPresented:Binding(get:{cancelTarget != nil},set:{if !$0{cancelTarget=nil}}),titleVisibility:.visible){
            Button("ยืนยันยกเลิก",role:.destructive){if let p=cancelTarget{ledger.cancel(p)};cancelTarget=nil}
            Button("กลับ",role:.cancel){cancelTarget=nil}
        }message:{Text("เปลี่ยนประวัติใน PayLens เท่านั้น")}
        .overlay(alignment:.top) {
            if showNotice {
                Text(notice).font(.subheadline.bold()).padding(12)
                    .foregroundStyle(.white).background(green,in:Capsule())
                    .padding(.top,8).transition(.move(edge:.top).combined(with:.opacity))
                    .allowsHitTesting(false)
            }
        }
        .task(id:showNotice) {
            if showNotice { try? await Task.sleep(nanoseconds:2_000_000_000)
                if !Task.isCancelled { withAnimation { showNotice=false } }
            }
        }
    }
    private var summary:some View{
        VStack(alignment:.trailing,spacing:3){
            Text("ยอดรับชำระ (บาท)").font(.caption).foregroundStyle(.secondary)
            Text(calc.expression.isEmpty ? "0":calc.expression).font(.subheadline).lineLimit(1).truncationMode(.head)
            Text(calc.display).font(.system(size:42,weight:.bold,design:.rounded)).minimumScaleFactor(0.45).lineLimit(1).foregroundStyle(green)
        }.frame(maxWidth:.infinity,alignment:.trailing).padding(12).background(mint,in:RoundedRectangle(cornerRadius:16))
    }
    private var keypad:some View{
        VStack(spacing:7){
            ForEach(Array([["AC","⌫","÷"],["7","8","9","×"],["4","5","6","−"],["1","2","3","+"],["0",".","="]].enumerated()),id:\.offset){_,row in
                HStack(spacing:7){ForEach(row,id:\.self){key in
                    Button{
                        UISelectionFeedbackGenerator().selectionChanged()
                        withAnimation(.spring(response:0.22,dampingFraction:0.8)){calc.key(key)}
                    }label:{
                        Text(key).font(.system(size:27,weight:.semibold,design:.rounded)).minimumScaleFactor(0.5)
                            .frame(maxWidth:.infinity,maxHeight:.infinity)
                            .foregroundStyle(key=="=" ? .white:green)
                            .background(key=="=" ? green:["÷","×","−","+","AC","⌫"].contains(key) ? mint:Color.white,in:RoundedRectangle(cornerRadius:12))
                    }.buttonStyle(PressStyle())
                }}.frame(maxHeight:.infinity)
            }
        }.frame(maxHeight:.infinity)
    }
    private var submit:some View{
        Button{
            guard let cents=calc.cents,demo || PromptQR.normalize(proxy) != nil else{return}
            UIImpactFeedbackGenerator(style:.medium).impactOccurred()
            active=ledger.create(cents,PromptQR.normalize(proxy) ?? "",demo)
        }label:{
            Label("สร้าง QR",systemImage:"qrcode").font(.headline).frame(maxWidth:.infinity).padding(14).foregroundStyle(.white)
                .background(calc.cents != nil && (demo || PromptQR.normalize(proxy) != nil) ? green:Color.gray,in:RoundedRectangle(cornerRadius:14))
        }.buttonStyle(PressStyle()).disabled(calc.cents==nil || (!demo && PromptQR.normalize(proxy)==nil))
    }
    private func announce(_ cents:Int){
        let u=AVSpeechUtterance(string:"รับชำระ "+money(cents)+" บาท")
        u.voice=AVSpeechSynthesisVoice(language:"th-TH")
        u.rate=Float(0.42*speech).clamped(to:0.2...0.65);synth.speak(u)
    }
}
private extension Float{func clamped(to r:ClosedRange<Float>)->Float{min(max(self,r.lowerBound),r.upperBound)}}
struct PressStyle:ButtonStyle{
    func makeBody(configuration:Configuration)->some View{configuration.label.scaleEffect(configuration.isPressed ? 0.94:1).animation(.spring(response:0.2,dampingFraction:0.75),value:configuration.isPressed)}
}
struct PaymentSheet:View{
    let payment:Payment
    @Binding var front:Bool
    let onReading:(String,Int)->String?
    let onDemo:()->Void
    @Environment(\.dismiss) private var dismiss
    @StateObject private var camera=SlipCamera()
    @State private var error=""
    @State private var completed=false
    @State private var orientation:AVCaptureVideoOrientation = .portrait
    var body:some View{
        GeometryReader{g in
            VStack(spacing:8){
                HStack{Text("ชำระเงินและยื่นสลิป").font(.headline);Spacer();Button{dismiss()}label:{Image(systemName:"xmark").padding(9)}}
                if g.size.width>g.size.height{
                    HStack(spacing:10){qrPanel.frame(maxWidth:.infinity,maxHeight:.infinity);scanPanel.frame(maxWidth:.infinity,maxHeight:.infinity)}
                }else{
                    qrPanel.frame(maxHeight:g.size.height*0.42)
                    scanPanel.frame(maxHeight:.infinity)
                }
            }.padding(12).background(payBackground)
            .onAppear{updateOrientation();if !payment.demo{camera.delivered={raw,cents in
                guard !completed else{return}
                if let problem=onReading(raw,cents){error=problem}else{completed=true;camera.stop()}
            };camera.start(front:front)}}
            .onChange(of:g.size){_ in updateOrientation()}
            .onChange(of:front){value in if !payment.demo{camera.start(front:value)}}
            .onDisappear{camera.delivered=nil;camera.stop()}
        }
    }
    private func trackingBox(_ rect:CGRect,width:CGFloat,height:CGFloat,origin:CGPoint,color:Color,label:String)->some View{
        let r=rect.intersection(CGRect(x:0,y:0,width:1,height:1))
        let w=r.isNull ? 0:max(0,r.width*width)
        let h=r.isNull ? 0:max(0,r.height*height)
        return RoundedRectangle(cornerRadius:6).stroke(color,lineWidth:2)
            .overlay(alignment:.topLeading){Text(label).font(.caption2.bold()).foregroundStyle(color).padding(2).background(.black.opacity(0.6))}
            .frame(width:w,height:h)
            .position(x:origin.x+(r.isNull ? 0:r.midX*width),y:origin.y+(r.isNull ? 0:(1-r.midY)*height))
            .animation(.easeOut(duration:0.12),value:rect)
    }
    private func updateOrientation(){
        switch UIDevice.current.orientation{
        case .landscapeLeft:orientation = .landscapeRight
        case .landscapeRight:orientation = .landscapeLeft
        case .portraitUpsideDown:orientation = .portraitUpsideDown
        default:orientation = .portrait
        }
    }
    private var qrPanel:some View{
        VStack(spacing:5){
            if payment.demo{Text("QR ทดลอง").font(.caption).foregroundStyle(.orange)}
            if let payload=PromptQR.payload(payment),let img=PromptQR.image(payload){
                Image(uiImage:img).interpolation(.none).resizable().scaledToFit().padding(5).frame(maxWidth:.infinity,maxHeight:.infinity)
            }
            Text(money(payment.cents)+" บาท").font(.title.bold()).foregroundStyle(green)
            Text("ตรวจชื่อผู้รับก่อนโอน").font(.caption).foregroundStyle(.secondary)
        }.padding(10).frame(maxWidth:.infinity,maxHeight:.infinity).background(.white,in:RoundedRectangle(cornerRadius:16))
    }
    private var scanPanel:some View{
        VStack(spacing:5){
            if payment.demo{
                Text("โหมดทดลอง").foregroundStyle(.secondary).frame(maxHeight:.infinity)
                Button("จำลองการสแกนสลิป",action:onDemo).buttonStyle(.borderedProminent)
            }else{
                Text(error.isEmpty ? camera.reading.message:error).font(.footnote.bold()).foregroundStyle(error.isEmpty ? green:.red).lineLimit(2)
                ZStack{
                    CameraPreview(camera:camera,orientation:orientation).background(.black)
                    if camera.denied{Text("อนุญาตกล้องในตั้งค่า iOS").foregroundStyle(.white)}
                    else{
                        GeometryReader{g in
                            let reading=camera.reading
                            let aspect=max(0.1,reading.frameAspect)
                            let width=min(g.size.width,g.size.height*aspect)
                            let height=width/aspect
                            let origin=CGPoint(x:(g.size.width-width)/2,y:(g.size.height-height)/2)
                            if let qr=reading.qr {
                                trackingBox(qr,width:width,height:height,origin:origin,color:.green,label:"QR")
                            }else{
                                RoundedRectangle(cornerRadius:9).stroke(.green.opacity(0.85),style:StrokeStyle(lineWidth:3,dash:[24,10]))
                                    .frame(width:min(g.size.width,g.size.height)*0.63,height:min(g.size.width,g.size.height)*0.63)
                                    .position(x:g.size.width/2,y:g.size.height/2)
                            }
                            if let amount=reading.amountBox {
                                trackingBox(amount,width:width,height:height,origin:origin,color:.yellow,label:"ยอดเงิน")
                            }
                        }.allowsHitTesting(false)
                    }
                }.clipShape(RoundedRectangle(cornerRadius:14))
                HStack{
                    Button("AUTO"){camera.auto();error=""}
                    Slider(value:Binding(get:{Double(camera.zoom)},set:{camera.manual(CGFloat($0))}),in:1...max(1.01,Double(camera.maxZoom)))
                    Text(String(format:"%.1f×",Double(camera.zoom))).font(.caption)
                    Button{front.toggle();error=""}label:{Image(systemName:"camera.rotate")}
                }.font(.footnote).buttonStyle(.bordered)
            }
        }.padding(8).background(.white,in:RoundedRectangle(cornerRadius:16))
    }
}
