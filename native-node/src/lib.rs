use jni::{JNIEnv,objects::{JObject,JString},sys::jstring};
use std::{os::fd::{FromRawFd,OwnedFd},net::{Ipv4Addr,SocketAddrV4,UdpSocket},sync::atomic::{AtomicBool,Ordering}};
use serde_json::json;
static ACTIVE:AtomicBool=AtomicBool::new(false);
static CANCEL:AtomicBool=AtomicBool::new(false);
struct Guard;
impl Drop for Guard{fn drop(&mut self){ACTIVE.store(false,Ordering::Release);}}
#[no_mangle]
pub extern "system" fn Java_com_sendspinlite_rtp_NativeNode_cancel(_env:JNIEnv,_obj:JObject){
    CANCEL.store(true,Ordering::Release);
}
#[no_mangle]
pub extern "system" fn Java_com_sendspinlite_rtp_NativeNode_run(mut env:JNIEnv,obj:JObject,host:JString,remote:i32,local:i32,play:u8)->jstring{
    let mut socket_info=json!({"stage":"setup"});
    let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(||->Result<serde_json::Value,Box<dyn std::error::Error>>{
        if ACTIVE.compare_exchange(false,true,Ordering::AcqRel,Ordering::Acquire).is_err(){return Err("native session already active".into());}
        let _guard=Guard; CANCEL.store(false,Ordering::Release);
        let host:String=env.get_string(&host)?.into();
        let ip:Ipv4Addr=host.parse()?;
        if !(ip.is_private()||ip.is_loopback())||!(1024..=65535).contains(&remote)||!(1024..=65535).contains(&local){return Err("private IPv4 and valid ports required".into());}
        socket_info["stage"]=json!("android_wifi_socket");
        let fd=env.call_method(&obj,"openWifiSocket","(I)I",&[jni::objects::JValue::Int(local)])?.i()?;
        if fd<0{return Err("Android Wi-Fi socket setup failed".into());}
        // Kotlin transfers ownership of a duplicated, network-bound descriptor.
        let owned=unsafe{OwnedFd::from_raw_fd(fd)};
        let s=UdpSocket::from(owned);
        socket_info["local_before_connect"]=json!(s.local_addr()?.to_string());
        socket_info["stage"]=json!("udp_connect");
        s.connect(SocketAddrV4::new(ip,remote as u16))?;
        socket_info["local"]=json!(s.local_addr()?.to_string());
        socket_info["peer"]=json!(s.peer_addr()?.to_string());
        socket_info["stage"]=json!("receive_session");
        // Reuse a single direct PCM buffer; Java copies synchronously to a bounded audio queue.
        let mut staging=[0u8;1460];
        let direct=unsafe{env.new_direct_byte_buffer(staging.as_mut_ptr(),staging.len())?};
        let direct_obj=JObject::from(direct);
        let mut row=opensurround_bench::network::receive_session(s,||CANCEL.load(Ordering::Acquire),|pcm|{
            if play!=0{
                staging[..pcm.len()].copy_from_slice(pcm);
                let ok=env.call_method(&obj,"offerPcm","(Ljava/nio/ByteBuffer;I)Z",&[jni::objects::JValue::Object(&direct_obj),jni::objects::JValue::Int(pcm.len() as i32)])?.z()?;
                if !ok{return Err("audio queue rejected PCM".into());}
            }
            Ok(())
        })?;
        row["audio_requested"]=json!(play!=0);
        Ok(row)
    }));
    // Clear pending Java exceptions before creating a diagnostic string.
    if env.exception_check().unwrap_or(false){let _=env.exception_clear();}
    let mut row=match result{Ok(Ok(v))=>v,Ok(Err(e))=>json!({"qualified":false,"error":e.to_string()}),Err(_)=>json!({"qualified":false,"error":"native panic"})};
    row["socket"]=socket_info;
    env.new_string(row.to_string()).map(|s|s.into_raw()).unwrap_or(std::ptr::null_mut())
}
