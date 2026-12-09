sub init()
    m.mediaGroup = m.top.findNode("mediaGroup")
    m.videoPlayer = m.top.findNode("videoPlayer")
    m.photoPoster = m.top.findNode("photoPoster")
    m.audioGroup = m.top.findNode("audioGroup")
    m.audioTitle = m.top.findNode("audioTitle")
    m.canvasGroup = m.top.findNode("canvasGroup")
    m.mirrorTimer = m.top.findNode("mirrorTimer")
    m.laserDot = m.top.findNode("laserDot")
    m.queue = []
    m.currentIndex = 0
    m.rotationDeg = 0
    m.aspectMode = "FIT"
    m.mirrorLatestUrl = ""
    m.mirrorTick = 0

    m.videoPlayer.observeField("state", "onVideoStateChanged")
    m.mirrorTimer.observeField("fire", "onMirrorTick")

    m.wsTask = CreateObject("roSGNode", "WsServerTask")
    m.wsTask.observeField("wsMessageJson", "onWsMessage")
    m.wsTask.control = "RUN"
    m.top.setFocus(true)
end sub

sub onWsMessage()
    raw = m.wsTask.wsMessageJson
    if raw = "" then return
    msg = ParseJson(raw)
    if msg = invalid then return

    if msg.type = "MediaPlayQueue"
        m.queue = msg.items
        m.currentIndex = msg.startIndex
        playCurrentItem()
    else if msg.type = "MediaSetTransform"
        m.rotationDeg = msg.rotationDegrees
        m.aspectMode = msg.aspectMode
        applyTransform()
    else if msg.type = "MediaControl"
        if msg.action = "NEXT" and m.currentIndex + 1 < m.queue.count()
            m.currentIndex = m.currentIndex + 1
            playCurrentItem()
        else if msg.action = "PREV" and m.currentIndex > 0
            m.currentIndex = m.currentIndex - 1
            playCurrentItem()
        else if msg.action = "PLAY_PAUSE"
            if m.videoPlayer.state = "playing" then m.videoPlayer.control = "pause" else m.videoPlayer.control = "resume"
        end if
    else if msg.type = "LaserMove"
        m.laserDot.visible = msg.visible
        m.laserDot.translation = [msg.x * 1920 - 12, msg.y * 1080 - 12]
    else if msg.type = "CanvasClear"
        m.canvasGroup.removeChildrenIndex(m.canvasGroup.getChildCount(), 0)
    else if msg.type = "DrawStrokeStart" or msg.type = "DrawStrokeMove"
        dot = CreateObject("roSGNode", "Rectangle")
        dot.width = 10
        dot.height = 10
        dot.color = "0x38BDF8FF"
        dot.translation = [msg.x * 1920, msg.y * 1080]
        m.canvasGroup.appendChild(dot)
    else if msg.type = "MirrorStart"
        m.videoPlayer.visible = false
        m.audioGroup.visible = false
        m.photoPoster.visible = true
        m.mirrorLatestUrl = msg.streamUrl.replace("/stream.mjpeg", "/latest.jpg")
        m.mirrorTimer.control = "start"
        applyTransform()
    else if msg.type = "MirrorStop"
        m.mirrorTimer.control = "stop"
        m.photoPoster.visible = false
    end if
end sub

sub onMirrorTick()
    if m.mirrorLatestUrl = "" then return
    m.mirrorTick = m.mirrorTick + 1
    m.photoPoster.uri = m.mirrorLatestUrl + "?t=" + m.mirrorTick.toStr()
end sub

sub playCurrentItem()
    if m.queue.count() = 0 then return
    item = m.queue[m.currentIndex]
    m.videoPlayer.visible = false
    m.photoPoster.visible = false
    m.audioGroup.visible = false

    if item.kind = "PHOTO"
        m.photoPoster.uri = item.url
        m.photoPoster.visible = true
    else if item.kind = "AUDIO"
        m.audioGroup.visible = true
        m.audioTitle.text = item.title
        content = CreateObject("roSGNode", "ContentNode")
        content.url = item.url
        m.videoPlayer.content = content
        m.videoPlayer.control = "play"
    else
        m.videoPlayer.visible = true
        content = CreateObject("roSGNode", "ContentNode")
        content.url = item.url
        content.streamFormat = "mp4"
        m.videoPlayer.content = content
        m.videoPlayer.control = "play"
    end if
    applyTransform()
end sub

sub applyTransform()
    ' SceneGraph rotation is in radians counter-clockwise, so negate degrees * pi/180
    m.mediaGroup.rotation = -1.0 * m.rotationDeg * 0.0174532925
    if m.aspectMode = "FILL"
        m.photoPoster.loadDisplayMode = "scaleToZoom"
    else if m.aspectMode = "STRETCH"
        m.photoPoster.loadDisplayMode = "scaleToFill"
    else
        m.photoPoster.loadDisplayMode = "scaleToFit"
    end if
end sub

sub onVideoStateChanged()
    if m.videoPlayer.state = "finished" and m.currentIndex + 1 < m.queue.count()
        m.currentIndex = m.currentIndex + 1
        playCurrentItem()
    end if
end sub

function onKeyEvent(key as string, press as boolean) as boolean
    if press and key = "back"
        m.videoPlayer.control = "stop"
        return false ' Exits channel cleanly back to Roku Home
    end if
    return false
end function
