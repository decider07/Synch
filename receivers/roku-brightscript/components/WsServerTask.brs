sub init()
    m.top.functionName = "runServerLoop"
end sub

sub runServerLoop()
    port = CreateObject("roMessagePort")
    ' UDP discovery responder on 8765
    udp = CreateObject("roDatagramSocket")
    udp.setMessagePort(port)
    udp.bindToPort(8765)
    udp.notifyReadable(true)

    ' TCP / HTTP / WebSocket listener on 8765
    tcp = CreateObject("roStreamSocket")
    tcp.setMessagePort(port)
    addr = CreateObject("roSocketAddress")
    addr.setPort(8765)
    tcp.setAddress(addr)
    tcp.listen(8)
    tcp.notifyReadable(true)

    clients = {}
    wsClients = {}

    while true
        msg = wait(100, port)
        if type(msg) = "roSocketEvent"
            sockId = msg.getSocketID()
            if sockId = udp.getID() and udp.isReadable()
                data = udp.receiveStr(1024)
                if data.trim() = "CYTV_DISCOVER_V1"
                    hello = "CYTV_HELLO_V1|{""deviceName"":""Roku TV"",""platform"":""ROKU"",""receiverPort"":8765,""supportsSystemOverlay"":false}"
                    udp.sendStr(hello)
                end if
            else if sockId = tcp.getID() and tcp.isReadable()
                client = tcp.accept()
                if client <> invalid
                    client.setMessagePort(port)
                    client.notifyReadable(true)
                    clients[client.getID().toStr()] = client
                end if
            else
                c = clients[sockId.toStr()]
                if c <> invalid and c.isReadable()
                    raw = c.receiveStr(8192)
                    if raw.len() = 0
                        c.close()
                        clients.delete(sockId.toStr())
                        wsClients.delete(sockId.toStr())
                    else if wsClients[sockId.toStr()] <> invalid
                        decoded = decodeWsTextFrame(raw)
                        if decoded <> "" then m.top.wsMessageJson = decoded
                    else if raw.instr("Upgrade: websocket") >= 0
                        sendWsHandshake(c, raw)
                        wsClients[sockId.toStr()] = true
                    else if raw.instr("GET /ping") >= 0
                        resp = "HTTP/1.1 200 OK" + chr(13) + chr(10) + "Content-Type: application/json" + chr(13) + chr(10) + chr(13) + chr(10) + "{""deviceName"":""Roku TV"",""platform"":""ROKU""}"
                        c.sendStr(resp)
                        c.close()
                        clients.delete(sockId.toStr())
                    end if
                end if
            end if
        end if
    end while
end sub

sub sendWsHandshake(sock as object, req as string)
    key = ""
    lines = req.split(chr(10))
    for each ln in lines
        if lcase(ln).instr("sec-websocket-key:") >= 0
            key = ln.mid(ln.instr(":") + 1).trim()
        end if
    end for
    ba = CreateObject("roByteArray")
    ba.fromAsciiString(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
    digest = CreateObject("roEVPDigest")
    digest.setup("sha1")
    accept = digest.process(ba).toBase64String()
    hdr = "HTTP/1.1 101 Switching Protocols" + chr(13) + chr(10) + "Upgrade: websocket" + chr(13) + chr(10) + "Connection: Upgrade" + chr(13) + chr(10) + "Sec-WebSocket-Accept: " + accept + chr(13) + chr(10) + chr(13) + chr(10)
    sock.sendStr(hdr)
end sub

function decodeWsTextFrame(raw as string) as string
    idx = raw.instr("{")
    if idx >= 0 then return raw.mid(idx)
    return ""
end function
