use anyhow::{Result, anyhow};
use std::mem::size_of;
use windows::Win32::{
    Foundation::{GlobalFree, HANDLE},
    System::{
        DataExchange::{CloseClipboard, EmptyClipboard, OpenClipboard, SetClipboardData},
        Memory::{GMEM_MOVEABLE, GlobalAlloc, GlobalLock, GlobalUnlock},
    },
    UI::Input::KeyboardAndMouse::{
        INPUT, INPUT_0, INPUT_KEYBOARD, KEYBD_EVENT_FLAGS, KEYBDINPUT, KEYEVENTF_EXTENDEDKEY,
        KEYEVENTF_KEYUP, KEYEVENTF_UNICODE, SendInput, VIRTUAL_KEY, VK_RETURN, VK_TAB,
    },
};

fn key(vk: u16, scan: u16, flags: KEYBD_EVENT_FLAGS) -> INPUT {
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: VIRTUAL_KEY(vk),
                wScan: scan,
                dwFlags: flags,
                ..Default::default()
            },
        },
    }
}

fn send_inputs(inputs: &[INPUT]) -> Result<()> {
    if !inputs.is_empty() {
        let count = unsafe { SendInput(inputs, size_of::<INPUT>() as i32) } as usize;
        if count != inputs.len() {
            let releases: Vec<_> = inputs[count..]
                .iter()
                .copied()
                .filter(|input| unsafe { input.Anonymous.ki.dwFlags.contains(KEYEVENTF_KEYUP) })
                .collect();
            unsafe {
                SendInput(&releases, size_of::<INPUT>() as i32);
            }
            return Err(anyhow!("SendInput rejected the input"));
        }
    }
    Ok(())
}

fn key_flags(code: u16) -> KEYBD_EVENT_FLAGS {
    match code {
        0x21..=0x28 | 0x2d | 0x2e | 0x5b | 0x5c | 0x6f | 0xa3 | 0xa5 | 0xad..=0xb7 => {
            KEYEVENTF_EXTENDEDKEY
        }
        _ => KEYBD_EVENT_FLAGS(0),
    }
}

pub(super) fn hotkey(keys: &[u16]) -> Result<()> {
    let inputs: Vec<_> = keys
        .iter()
        .map(|code| key(*code, 0, key_flags(*code)))
        .chain(
            keys.iter()
                .rev()
                .map(|code| key(*code, 0, key_flags(*code) | KEYEVENTF_KEYUP)),
        )
        .collect();
    send_inputs(&inputs)
}

pub(super) fn hotkey_down(keys: &[u16]) -> Result<()> {
    let inputs: Vec<_> = keys
        .iter()
        .map(|code| key(*code, 0, key_flags(*code)))
        .collect();
    send_inputs(&inputs)
}

pub(super) fn hotkey_up(keys: &[u16]) -> Result<()> {
    let inputs: Vec<_> = keys
        .iter()
        .rev()
        .map(|code| key(*code, 0, key_flags(*code) | KEYEVENTF_KEYUP))
        .collect();
    send_inputs(&inputs)
}

pub(super) fn type_text(text: &str) -> Result<()> {
    let inputs: Vec<_> = text
        .encode_utf16()
        .flat_map(|code| match code {
            9 => [
                key(VK_TAB.0, 0, KEYBD_EVENT_FLAGS(0)),
                key(VK_TAB.0, 0, KEYEVENTF_KEYUP),
            ],
            10 => [
                key(VK_RETURN.0, 0, KEYBD_EVENT_FLAGS(0)),
                key(VK_RETURN.0, 0, KEYEVENTF_KEYUP),
            ],
            _ => [
                key(0, code, KEYEVENTF_UNICODE),
                key(0, code, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP),
            ],
        })
        .collect();
    send_inputs(&inputs)
}

pub(super) fn copy_clipboard(text: &str) -> Result<()> {
    let utf16: Vec<u16> = text.encode_utf16().chain([0]).collect();
    let bytes = utf16.len() * size_of::<u16>();
    unsafe {
        OpenClipboard(None).map_err(|_| anyhow!("Clipboard busy"))?;
        let result = (|| -> Result<()> {
            EmptyClipboard().map_err(|_| anyhow!("Clipboard clear failed"))?;
            let mem =
                GlobalAlloc(GMEM_MOVEABLE, bytes).map_err(|_| anyhow!("Clipboard alloc failed"))?;
            let ptr = GlobalLock(mem) as *mut u16;
            if ptr.is_null() {
                let _ = GlobalFree(Some(mem));
                return Err(anyhow!("Clipboard lock failed"));
            }
            std::ptr::copy_nonoverlapping(utf16.as_ptr(), ptr, utf16.len());
            let _ = GlobalUnlock(mem);
            const CF_UNICODETEXT_ID: u32 = 13;
            if SetClipboardData(CF_UNICODETEXT_ID, Some(HANDLE(mem.0))).is_err() {
                let _ = GlobalFree(Some(mem));
                return Err(anyhow!("Clipboard write failed"));
            }
            Ok(())
        })();
        let _ = CloseClipboard();
        result
    }
}
