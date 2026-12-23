import Foundation
import SwiftUI
import UIKit
import CoreImage
import CoreImage.CIFilterBuiltins
import AVFoundation

enum LedgerStatus: String, Codable { case pending, paid, cancelled }
struct Payment: Identifiable, Codable, Equatable {
    var id = UUID()
    let cents: Int
    var date = Date()
    let proxy: String
    let demo: Bool
    var status: LedgerStatus = .pending
    var reference: String?
    enum CodingKeys: String, CodingKey { case id,cents,date,proxy,demo,status,reference }
    init(cents: Int, proxy: String, demo: Bool) {
        self.cents = cents; self.proxy = proxy; self.demo = demo
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(UUID.self, forKey: .id)
        cents = try c.decode(Int.self, forKey: .cents)
        date = try c.decode(Date.self, forKey: .date)
        proxy = try c.decode(String.self, forKey: .proxy)
        demo = try c.decode(Bool.self, forKey: .demo)
        status = try c.decode(LedgerStatus.self, forKey: .status)
        reference = try c.decodeIfPresent(String.self, forKey: .reference)
    }
}
func money(_ cents: Int) -> String {
    let f = NumberFormatter(); f.numberStyle = .decimal; f.minimumFractionDigits = 2; f.maximumFractionDigits = 2
    return f.string(from: NSNumber(value: Double(cents)/100)) ?? String(format:"%.2f",Double(cents)/100)
}
enum PromptQR {
    static func normalize(_ input: String) -> String? {
        var s = input.trimmingCharacters(in: .whitespacesAndNewlines)
        for c in [" ", "-", "(", ")"] { s = s.replacingOccurrences(of:c,with:"") }
        if s.hasPrefix("+66") { s = "0" + s.dropFirst(3) }
        return s.range(of:"^(0[689][0-9]{8}|[0-9]{13}|[0-9]{15})$",options:.regularExpression) == nil ? nil : s
    }
    private static func tlv(_ tag: String,_ value: String) -> String { tag + String(format:"%02d",value.utf8.count) + value }
    static func crc(_ s: String) -> String {
        var value: UInt16 = 0xffff
        for byte in s.utf8 {
            value ^= UInt16(byte) << 8
            for _ in 0..<8 { value = (value << 1) ^ ((value & 0x8000) != 0 ? 0x1021 : 0) }
        }
        return String(format:"%04X",Int(value))
    }
    static func payload(_ payment: Payment) -> String? {
        if payment.demo { return "PAYLENS-DEMO:\(payment.id.uuidString)" }
        guard let id=normalize(payment.proxy), (1...99999999).contains(payment.cents) else { return nil }
        let target = id.count == 10 ? tlv("01","0066"+id.dropFirst()) : tlv(id.count == 13 ? "02":"03",id)
        let body=tlv("00","01")+tlv("01","12")+tlv("29",tlv("00","A000000677010111")+target)+tlv("53","764")+tlv("54",String(format:"%d.%02d",payment.cents/100,payment.cents%100))+tlv("58","TH")+"6304"
        return body+crc(body)
    }
    static func image(_ payload: String) -> UIImage? {
        let filter=CIFilter.qrCodeGenerator()
        filter.message=Data(payload.utf8); filter.correctionLevel="M"
        guard let image=filter.outputImage else { return nil }
        let padded=image.composited(over: CIImage(color:.white).cropped(to:image.extent.insetBy(dx:-4,dy:-4)))
        guard let cg=CIContext().createCGImage(padded,from:padded.extent) else { return nil }
        return UIImage(cgImage:cg)
    }
}
struct Calculator {
    var parts:[String]=[]
    var entry=""
    var finished=false
    var expression:String { (parts+[entry]).filter{ !$0.isEmpty }.joined(separator:" ") }
    var incomplete:Bool { entry.isEmpty && !parts.isEmpty }
    var result:Decimal? {
        guard !incomplete else { return nil }
        let tokens=parts+[entry.isEmpty ? "0":entry]
        guard var factor=Decimal(string:tokens[0]) else { return nil }
        var total=Decimal.zero
        var sign=Decimal(1)
        var i=1
        while i<tokens.count {
            guard let next=Decimal(string:tokens[i+1]) else { return nil }
            switch tokens[i] {
            case "×":factor *= next
            case "÷":guard next != 0 else { return nil };factor /= next
            case "+","−":total += sign*factor;sign=tokens[i]=="+" ? 1 : -1;factor=next
            default:return nil
            }
            if factor.isNaN || total.isNaN { return nil }
            i += 2
        }
        var value=total+sign*factor, rounded=Decimal.zero
        guard !value.isNaN else { return nil }
        NSDecimalRound(&rounded,&value,2,.plain)
        return rounded
    }
    var cents:Int? {
        guard let n=result,n>=Decimal(string:"0.01")!,n<=Decimal(string:"999999.99")! else{return nil}
        return NSDecimalNumber(decimal:n*100).intValue
    }
    var display:String {
        if incomplete{return "…"}
        guard let n=result else{return "คำนวณไม่ได้"}
        if let c=cents{return money(c)}
        return NSDecimalNumber(decimal:n).stringValue
    }
    mutating func key(_ k:String) {
        if k=="AC"{self=Calculator();return}
        if k=="⌫" {
            if !entry.isEmpty{entry.removeLast();if entry=="-"{entry=""}}
            else if parts.count>=2{parts.removeLast();entry=parts.removeLast()}
            finished=false;return
        }
        if k=="=" {
            guard let n=result,abs(n)<=Decimal(string:"999999.99")! else{return}
            self=Calculator(entry:NSDecimalNumber(decimal:n).stringValue,finished:true);return
        }
        if ["+","−","×","÷"].contains(k) {
            if incomplete{parts[parts.count-1]=k;return}
            guard !entry.isEmpty,parts.count<40 else{return}
            parts += [entry,k];entry="";finished=false;return
        }
        if finished{self=Calculator()}
        if k=="." { if !entry.contains("."){entry=(entry.isEmpty ? "0":entry)+"."};return }
        guard k.count==1,k.first?.isASCII==true,k.first?.isNumber==true else{return}
        if let point=entry.firstIndex(of:"."),entry.distance(from:point,to:entry.endIndex)>2{return}
        let next=(entry=="0" ? "":entry)+k
        if next.count<=10,let n=Decimal(string:next),abs(n)<=Decimal(string:"999999.99")!{entry=next}
    }
}
