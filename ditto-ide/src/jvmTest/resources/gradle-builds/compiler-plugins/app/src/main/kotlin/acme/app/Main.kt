package acme.app

import acme.shared.Shape

class Base

class Main : Base()

// Opened by the plugin of its own project, not of this one.
class Circle : Shape() { override fun area() = 3 }
