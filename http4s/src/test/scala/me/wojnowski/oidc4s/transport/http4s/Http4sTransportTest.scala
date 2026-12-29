package me.wojnowski.oidc4s.transport.http4s

import me.wojnowski.oidc4s.transport.Transport
import me.wojnowski.oidc4s.transport.Transport.Error.InvalidUrl
import me.wojnowski.oidc4s.transport.Transport.Error.UnexpectedError
import me.wojnowski.oidc4s.transport.Transport.Error.UnexpectedResponse

import cats.effect.IO
import cats.effect.Resource

import org.http4s.Header
import org.http4s.HttpApp
import org.http4s.Method
import org.http4s.Response
import org.http4s.Status
import org.http4s.client.Client
import org.typelevel.ci.CIString

import scala.concurrent.duration.FiniteDuration

import munit.CatsEffectSuite

class Http4sTransportTest extends CatsEffectSuite {

  val correctUrl = "http://appleid.apple.com/.well-known/openid-configuration"

  private def respondingWith(status: Status, body: String, headers: (String, String)*): Client[IO] =
    Client.fromHttpApp(HttpApp[IO] { request =>
      if (request.method == Method.GET && request.uri.renderString == correctUrl)
        IO.pure(
          Response[IO](status)
            .withEntity(body)
            .putHeaders(headers.map { case (name, value) => Header.Raw(CIString(name), value) })
        )
      else IO.pure(Response[IO](Status.NotFound))
    })

  test("Invalid URL") {
    val transport = Http4sTransport.instance(respondingWith(Status.Ok, "data"))

    val invalidUrl = "http://[broken"

    transport.get(invalidUrl).assertEquals(Left(InvalidUrl(invalidUrl)))
  }

  test("Unexpected response") {
    val transport = Http4sTransport.instance(respondingWith(Status.InternalServerError, "oops"))

    transport.get(correctUrl).assertEquals(Left(UnexpectedResponse(500, Some("oops"))))
  }

  test("Connection error") {
    val transport = Http4sTransport.instance(
      Client[IO](_ => Resource.raiseError[IO, Nothing, Throwable](new RuntimeException("connection refused")))
    )

    transport.get(correctUrl).map(result => assert(result.left.exists(_.isInstanceOf[UnexpectedError]), result))
  }

  test("Correct response (no cache headers)") {
    val transport = Http4sTransport.instance(respondingWith(Status.Ok, "data"))

    transport.get(correctUrl).assertEquals(Right(Transport.Response("data", expiresIn = None)))
  }

  test("Correct response (invalid cache headers)") {
    val transport = Http4sTransport.instance(respondingWith(Status.Ok, "data", "Cache-Control" -> "this-makes-no-sense"))

    transport.get(correctUrl).assertEquals(Right(Transport.Response("data", expiresIn = None)))
  }

  test("Correct response (valid cache headers, no age)") {
    val transport = Http4sTransport.instance(
      respondingWith(Status.Ok, "data", "Cache-Control" -> "no-transform,max-age=86400,stale-while-revalidate")
    )

    transport.get(correctUrl).assertEquals(Right(Transport.Response("data", expiresIn = Some(FiniteDuration(1, "day")))))
  }

  test("Correct response (valid cache headers, age present)") {
    val transport = Http4sTransport.instance(
      respondingWith(
        Status.Ok,
        "data",
        "Cache-Control" -> "no-transform,max-age=86400,stale-while-revalidate",
        "Age" -> "3600"
      )
    )

    transport.get(correctUrl).assertEquals(Right(Transport.Response("data", expiresIn = Some(FiniteDuration(23, "hours")))))
  }

}
