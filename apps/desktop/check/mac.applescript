-- The hand on the screen for check/run.mjs on a Mac: keys, and the notices at the top right.
on run argv
	set what to item 1 of argv
	if what is "clear" then return press("Close", "")
	if what is "allow" then return press("Allow", "")
	if what is "notice" then return press("", item 2 of argv)
	if what is "windows" then
		tell application "System Events" to return count of windows of (first process whose unix id is ((item 2 of argv) as integer))
	end if
	tell application "System Events"
		set frontmost of (first process whose unix id is ((item 2 of argv) as integer)) to true
		delay 1
		if what is "back" then keystroke "[" using command down
		if what is "forward" then keystroke "]" using command down
		if what is "close" then keystroke "w" using command down
		if what is "yes" then key code 36
		if what is "search" then keystroke "s" using {control down, option down}
	end tell
end run

-- A button of a notice, or the notice with this text itself.
on press(button_name, notice_text)
	set seen to ""
	tell application "System Events"
		if (count of windows of process "NotificationCenter") is 0 then error "no notice is on the screen"
		set things to my all_of(window 1 of process "NotificationCenter", 1)
		set holder to missing value
		repeat with one in things
			set thing to contents of one
			set told to my told_by(thing)
			set seen to seen & told
			try
				repeat with doing in (actions of thing)
					if (name of doing) is "AXPress" then set holder to thing
					set act to my readable(name of doing) & "/" & my readable(description of doing)
					set seen to seen & " (" & act & ")"
					if button_name is not "" and act contains button_name and act does not contain "Don" then
						perform doing
						return "done"
					end if
				end repeat
			end try
			set seen to seen & "; "
			if button_name is not "" and told starts with "AXButton" and told contains button_name and told does not contain "Don" then
				perform action "AXPress" of thing
				return "done"
			end if
			-- The text is a part of the notice; the notice around it takes the click.
			if notice_text is not "" and told contains notice_text and holder is not missing value then
				perform action "AXPress" of holder
				return "done"
			end if
		end repeat
	end tell
	error "not found among " & (count of things) & ": " & seen
end press

on all_of(thing, depth)
	set found to {}
	if depth > 12 then return found
	tell application "System Events"
		try
			repeat with part in (UI elements of thing)
				set end of found to contents of part
				set found to found & my all_of(contents of part, depth + 1)
			end repeat
		end try
	end tell
	return found
end all_of

on told_by(thing)
	set told to ""
	tell application "System Events"
		try
			set told to role of thing
		end try
		try
			set told to told & "|" & my readable(name of thing)
		end try
		try
			set told to told & "|" & my readable(description of thing)
		end try
		try
			set told to told & "|" & my readable(value of thing)
		end try
	end tell
	return told
end told_by

on readable(raw)
	if raw is missing value then return ""
	return raw as text
end readable
