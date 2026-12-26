-- The hand on the screen for check/run.mjs on a Mac: keys, and the notices at the top right.
on run argv
	set what to item 1 of argv
	if what is "allow" then return press("Allow", "")
	if what is "notice" then return press("", item 2 of argv)
	tell application "System Events"
		set frontmost of (first process whose unix id is ((item 2 of argv) as integer)) to true
		delay 1
		if what is "back" then keystroke "[" using command down
		if what is "forward" then keystroke "]" using command down
		if what is "close" then keystroke "w" using command down
		if what is "search" then keystroke "s" using {control down, option down}
	end tell
end run

-- A button of a notice, or the notice with this text itself.
on press(button_name, notice_text)
	set seen to ""
	tell application "System Events" to tell process "NotificationCenter"
		if (count of windows) is 0 then error "no notice is on the screen"
		repeat with thing in (entire contents of window 1)
			try
				set told to (role of thing) & "|" & my readable(name of thing) & "|" & my readable(description of thing)
				set seen to seen & told & "; "
				repeat with doing in (actions of thing)
					set seen to seen & "(" & my readable(description of doing) & ") "
					if button_name is not "" and (description of doing) is button_name then
						perform doing
						return "done"
					end if
				end repeat
				if button_name is not "" and (role of thing) is "AXButton" and told contains button_name and told does not contain "Don" then
					perform action "AXPress" of thing
					return "done"
				end if
				if notice_text is not "" and (role of thing) is "AXGroup" and told contains notice_text then
					perform action "AXPress" of thing
					return "done"
				end if
			end try
		end repeat
	end tell
	error "not found among: " & seen
end press

on readable(raw)
	if raw is missing value then return ""
	return raw as text
end readable
