import mill._
import mill.scalalib._

object UartController extends ScalaModule {
  def scalaVersion = "2.13.10"

  def ivyDeps = Agg(
    ivy"com.github.spinalhdl::spinalhdl-core:1.9.4",
    ivy"com.github.spinalhdl::spinalhdl-lib:1.9.4"
  )

  object test extends Tests with TestModule.ScalaTest {
    def ivyDeps = Agg(
      ivy"org.scalatest::scalatest:3.2.15"
    )
  }
}