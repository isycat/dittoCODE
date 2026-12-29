package acme.shared

annotation class Open

@Open
class Shape { fun area() = 0 }

class Square : Shape()
