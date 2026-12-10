package org.rodoco.jedit.plugins.helloworld;

import org.gjt.sp.jedit.textarea.JEditTextArea;

public final class HelloWorldActions
{
	private HelloWorldActions()
	{
	}

	public static void insertHelloWorld(JEditTextArea textArea)
	{
		if (textArea != null && textArea.isEditable())
		{
			textArea.setSelectedText("HelloWorld");
		}
	}
}
